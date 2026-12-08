package cl.duoc.pedidos360.bff;

import java.util.concurrent.atomic.AtomicReference;
import org.springframework.boot.test.context.SpringBootTest;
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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class BackendJwtRelayTest {
    private static final String ISSUER = "https://issuer.example.invalid/eft";
    private static final String AUDIENCE = "api://pedidos360-eft";
    private static final String PATH = "/api/bff/catalog";
    private static final RSAKey TRUSTED_KEY = generateKey();
    private static HttpServer server;
    private static final AtomicReference<String> BEARER_RECIBIDO = new AtomicReference<>();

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
        server.createContext("/api/", exchange -> {
            try (exchange) {
                BEARER_RECIBIDO.set(exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION));
                exchange.sendResponseHeaders(200, -1);
            }
        });
        registry.add("catalog.service.url", () -> url(""));
        registry.add("orders.service.url", () -> url(""));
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
    void reenviaElJwtDeCadaSolicitudACatalogYOrders() throws Exception {
        String cliente = token("Cliente");
        mvc.perform(get("/api/bff/catalog").header(HttpHeaders.AUTHORIZATION, "Bearer " + cliente))
                .andExpect(status().isOk());
        assertEquals("Bearer " + cliente, BEARER_RECIBIDO.getAndSet(null));

        String operador = token("Operador");
        mvc.perform(patch("/api/bff/orders/1/estado").param("estado", "ACEPTADO")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operador))
                .andExpect(status().isOk());
        assertEquals("Bearer " + operador, BEARER_RECIBIDO.getAndSet(null));
    }

    @Test
    void deniegaStockDirectoRutasNoEnumeradasYHeadDePedidosAlCliente() throws Exception {
        String cliente = token("Cliente");
        String admin = token("Admin");
        mvc.perform(head("/api/bff/orders").header(HttpHeaders.AUTHORIZATION, "Bearer " + cliente))
                .andExpect(status().isForbidden());
        mvc.perform(patch("/api/bff/catalog/1/stock").header(HttpHeaders.AUTHORIZATION, "Bearer " + admin))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/bff/desconocido").header(HttpHeaders.AUTHORIZATION, "Bearer " + admin))
                .andExpect(status().isForbidden());
    }

    @Test
    void mantieneElPreflightCorsSinToken() throws Exception {
        mvc.perform(options("/api/bff/catalog")
                        .header(HttpHeaders.ORIGIN, "http://localhost:4200")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:4200"));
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
