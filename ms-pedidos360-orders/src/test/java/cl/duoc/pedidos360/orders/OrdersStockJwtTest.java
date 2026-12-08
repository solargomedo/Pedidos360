package cl.duoc.pedidos360.orders;

import cl.duoc.pedidos360.orders.client.CatalogClient;
import cl.duoc.pedidos360.orders.config.MessagingSecurityConfig;
import cl.duoc.pedidos360.orders.controller.PedidoController;
import cl.duoc.pedidos360.orders.entity.EstadoPedido;
import cl.duoc.pedidos360.orders.entity.Pedido;
import cl.duoc.pedidos360.orders.messaging.PedidoProducer;
import cl.duoc.pedidos360.orders.messaging.kafka.PedidoKafkaProducer;
import cl.duoc.pedidos360.orders.repository.PedidoRepository;
import cl.duoc.pedidos360.orders.service.PedidoService;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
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
import org.springframework.test.web.servlet.ResultActions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(PedidoController.class)
@Import({MessagingSecurityConfig.class, PedidoService.class, CatalogClient.class})
class OrdersStockJwtTest {
    private static final String ISSUER = "https://issuer.example.invalid/eft";
    private static final String AUDIENCE = "api://pedidos360-eft";
    private static final String PATH = "/api/orders";
    private static final RSAKey TRUSTED_KEY = generateKey();
    private static HttpServer server;
    private static final AtomicReference<String> BEARER_RECIBIDO = new AtomicReference<>();
    private static final AtomicInteger CATALOGO_STATUS = new AtomicInteger(204);

    @MockitoBean private PedidoRepository pedidos;
    @MockitoBean private PedidoProducer rabbit;
    @MockitoBean private PedidoKafkaProducer kafka;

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
        server.createContext("/api/catalog/productos/2/stock", exchange -> {
            try (exchange) {
                if (!"PATCH".equals(exchange.getRequestMethod())
                        || !"cantidad=3".equals(exchange.getRequestURI().getQuery())) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                BEARER_RECIBIDO.set(exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION));
                exchange.sendResponseHeaders(CATALOGO_STATUS.get(), -1);
            }
        });
        registry.add("catalog.service.url", () -> url(""));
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
    void operadorAceptaPedidoYCatalogRecibeElMismoJwt() throws Exception {
        Pedido pedido = pedidoCreado();
        when(pedidos.save(pedido)).thenReturn(pedido);
        CATALOGO_STATUS.set(204);
        String operador = token("Operador");
        aceptar(operador).andExpect(status().isOk()).andExpect(jsonPath("$.estado").value("ACEPTADO"));
        assertEquals("Bearer " + operador, BEARER_RECIBIDO.getAndSet(null));
        verify(pedidos).save(pedido);
        verify(kafka).publicar(any());
        verifyNoInteractions(rabbit);
    }

    @Test
    void conservaElRechazoDeCatalogYNoPersisteElCambio() throws Exception {
        Pedido pedido = pedidoCreado();
        String operador = token("Operador");
        for (int rejected : new int[] {401, 403}) {
            CATALOGO_STATUS.set(rejected);
            aceptar(operador).andExpect(status().is(rejected));
            assertEquals("Bearer " + operador, BEARER_RECIBIDO.getAndSet(null));
            assertEquals(EstadoPedido.CREADO, pedido.getEstado());
        }
        verify(pedidos, never()).save(any());
        verifyNoInteractions(kafka, rabbit);
    }

    private ResultActions aceptar(String jwt) throws Exception {
        return mvc.perform(patch(PATH + "/1/estado").param("estado", "ACEPTADO")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt));
    }

    private Pedido pedidoCreado() {
        Pedido pedido = new Pedido();
        pedido.setId(1L);
        pedido.setProductoId(2L);
        pedido.setCantidad(3);
        pedido.setEstado(EstadoPedido.CREADO);
        when(pedidos.findById(1L)).thenReturn(Optional.of(pedido));
        return pedido;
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
