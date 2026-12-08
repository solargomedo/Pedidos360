package cl.duoc.pedidos360;

import cl.duoc.pedidos360.config.SecurityConfig;
import cl.duoc.pedidos360.controller.ProductoController;
import cl.duoc.pedidos360.service.ProductoService;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.mockito.Mockito.verify;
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
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ProductoController.class)
@Import(SecurityConfig.class)
class CatalogJwtTest {
    private static final String ISSUER = "https://issuer.example.invalid/eft";
    private static final String AUDIENCE = "api://pedidos360-eft";
    private static final String PATH = "/api/catalog/productos";
    private static final RSAKey TRUSTED_KEY = generateKey();
    private static HttpServer server;
    private static final String PRODUCTO = """
            {"nombre":"Prueba EFT","precio":1000,"stock":5}
            """;

    @MockitoBean
    private ProductoService productos;

    @Autowired
    private MockMvc mvc;

    @DynamicPropertySource
    static void configureSecurity(DynamicPropertyRegistry registry) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/jwks", exchange -> {
            try (exchange) {
                byte[] body = new JWKSet(TRUSTED_KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        registry.add("ENTRA_JWT_ISSUER_URI", () -> ISSUER);
        registry.add("ENTRA_JWT_AUDIENCE", () -> AUDIENCE);
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", () -> url("/jwks"));
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void rechazaSolicitudSinJwtYTokensConFirmaOClaimsInvalidos() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        Instant valid = Instant.now().plusSeconds(300);
        for (String invalid : List.of(
                sign(generateKey(), ISSUER, AUDIENCE, valid, "Admin"),
                sign(TRUSTED_KEY, "https://otro.example.invalid", AUDIENCE, valid, "Admin"),
                sign(TRUSTED_KEY, ISSUER, "api://otra", valid, "Admin"),
                sign(TRUSTED_KEY, ISSUER, AUDIENCE, Instant.now().minusSeconds(300), "Admin"))) {
            mvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + invalid))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void consultasPermitidasParaLosTresRolesYStockSoloParaAdminYOperador() throws Exception {
        for (String role : List.of("Admin", "Operador", "Cliente")) {
            String bearer = "Bearer " + token(role);
            mvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().isOk());
            mvc.perform(head(PATH + "/1").header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().isOk());
            mvc.perform(patch(PATH + "/1/stock").param("cantidad", "2").header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().is(role.equals("Cliente") ? 403 : 200));
        }
        verify(productos, org.mockito.Mockito.times(2)).descontarStock(1L, 2);
    }

    @Test
    void mutacionesDeProductoSoloParaAdmin() throws Exception {
        for (String role : List.of("Admin", "Operador", "Cliente")) {
            String bearer = "Bearer " + token(role);
            int expected = role.equals("Admin") ? 200 : 403;
            mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(PRODUCTO))
                    .andExpect(status().is(expected));
            mvc.perform(put(PATH + "/1").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(PRODUCTO))
                    .andExpect(status().is(expected));
            mvc.perform(delete(PATH + "/1").header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().is(expected));
        }
        mvc.perform(get("/api/catalog/desconocido").header(HttpHeaders.AUTHORIZATION, "Bearer " + token("Admin")))
                .andExpect(status().isForbidden());
    }

    private static String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    private static String token(String role) throws JOSEException {
        return sign(TRUSTED_KEY, ISSUER, AUDIENCE, Instant.now().plusSeconds(300), role);
    }

    private static String sign(RSAKey key, String issuer, String audience, Instant expiration, String role)
            throws JOSEException {
        var claims = new JWTClaimsSet.Builder()
                .subject("usuario-prueba").issuer(issuer).audience(audience)
                .issueTime(Date.from(Instant.now().minusSeconds(600)))
                .expirationTime(Date.from(expiration))
                .claim("roles", List.of(role)).build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(TRUSTED_KEY.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("eft-local").generate();
        } catch (JOSEException error) {
            throw new IllegalStateException("No se pudo generar la clave de prueba", error);
        }
    }
}
