package cl.duoc.rabbitmqadmin.config;

import cl.duoc.rabbitmqadmin.service.RabbitmqAdminService;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "ENTRA_JWT_ISSUER_URI=https://issuer.example.invalid/eft",
        "ENTRA_JWT_AUDIENCE=api://rabbitmq-admin-eft"
})
@AutoConfigureMockMvc
class SignedJwtTest {
    private static final String ISSUER = "https://issuer.example.invalid/eft";
    private static final String AUDIENCE = "api://rabbitmq-admin-eft";
    private static final RSAKey TRUSTED_KEY = nuevaClave();
    private static HttpServer jwks;

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private RabbitmqAdminService service;

    @DynamicPropertySource
    static void configurarJwks(DynamicPropertyRegistry registry) throws IOException {
        jwks = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwks.createContext("/jwks", exchange -> {
            try (exchange) {
                byte[] body = new JWKSet(TRUSTED_KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        jwks.start();
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                () -> "http://127.0.0.1:" + jwks.getAddress().getPort() + "/jwks");
    }

    @AfterAll
    static void detenerJwks() {
        if (jwks != null) {
            jwks.stop(0);
        }
    }

    @Test
    void aceptaJwtFirmadoConEmisorAudienciaVigenciaYRolValidos() throws Exception {
        crearCola(token(TRUSTED_KEY, ISSUER, AUDIENCE, Instant.now().plusSeconds(300), "Admin"))
                .andExpect(status().isCreated());
        verify(service).crearCola("prueba.eft.jwt");
    }

    @Test
    void rechazaFirmaInvalidaAunqueElIdentificadorDeClaveCoincida() throws Exception {
        crearCola(token(nuevaClave(), ISSUER, AUDIENCE, Instant.now().plusSeconds(300), "Admin"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void rechazaEmisorIncorrecto() throws Exception {
        crearCola(token(TRUSTED_KEY, "https://otro.example.invalid", AUDIENCE,
                Instant.now().plusSeconds(300), "Admin")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void rechazaAudienciaIncorrecta() throws Exception {
        crearCola(token(TRUSTED_KEY, ISSUER, "api://otra", Instant.now().plusSeconds(300), "Admin"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void rechazaJwtExpirado() throws Exception {
        crearCola(token(TRUSTED_KEY, ISSUER, AUDIENCE, Instant.now().minusSeconds(300), "Admin"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void rechazaRolDistintoDeAdminAunqueElJwtSeaValido() throws Exception {
        crearCola(token(TRUSTED_KEY, ISSUER, AUDIENCE, Instant.now().plusSeconds(300), "Operador"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    private ResultActions crearCola(String token) throws Exception {
        return mvc.perform(post("/api/admin/rabbitmq/queues")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"nombre\":\"prueba.eft.jwt\"}"));
    }

    private static String token(RSAKey key, String issuer, String audience, Instant expires, String role)
            throws JOSEException {
        var claims = new JWTClaimsSet.Builder()
                .subject("usuario-prueba")
                .issuer(issuer)
                .audience(audience)
                .issueTime(Date.from(Instant.now().minusSeconds(600)))
                .expirationTime(Date.from(expires))
                .claim("roles", List.of(role))
                .build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(TRUSTED_KEY.getKeyID()).build(),
                claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private static RSAKey nuevaClave() {
        try {
            return new RSAKeyGenerator(2048).keyID("eft-local").generate();
        } catch (JOSEException error) {
            throw new IllegalStateException("No se pudo generar la clave de prueba", error);
        }
    }
}
