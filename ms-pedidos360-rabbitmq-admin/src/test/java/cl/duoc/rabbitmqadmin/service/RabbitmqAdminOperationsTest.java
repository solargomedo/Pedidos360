package cl.duoc.rabbitmqadmin.service;

import cl.duoc.rabbitmqadmin.controller.RabbitmqAdminController;
import cl.duoc.rabbitmqadmin.controller.RabbitmqAdminExceptionHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RabbitmqAdminOperationsTest {
    private static final String BASE = "/api/admin/rabbitmq";
    private static final String QUEUE = "/api/queues/%2F/prueba.eft.cola";
    private static final String EXCHANGE = "/api/exchanges/%2F/prueba.eft.exchange";
    private static final String PAIR = "/api/bindings/%2F/e/prueba.eft.exchange/q/prueba.eft.cola";
    private static final String BINDING = """
            {"exchange":"prueba.eft.exchange","cola":"prueba.eft.cola","routingKey":"eft/a"}
            """;

    private final List<Request> requests = new ArrayList<>();
    private HttpServer server;
    private MockMvc mvc;
    private volatile int upstreamStatus = 204;
    private volatile String upstreamBody = "";

    @BeforeEach
    void iniciarManagementSimulado() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/", exchange -> {
            try (exchange) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                synchronized (requests) {
                    requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().toString(), body));
                }
                boolean listarBindings = "GET".equals(exchange.getRequestMethod());
                byte[] response = (listarBindings || upstreamStatus != 204 ? upstreamBody : "")
                        .getBytes(StandardCharsets.UTF_8);
                int status = listarBindings && upstreamStatus == 204 ? 200 : upstreamStatus;
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, status == 204 ? -1 : response.length);
                if (status != 204) {
                    exchange.getResponseBody().write(response);
                }
            }
        });
        server.start();
        var service = new RabbitmqAdminService("http://127.0.0.1:" + server.getAddress().getPort(),
                "usuario-prueba", "clave-prueba", "/");
        mvc = MockMvcBuilders.standaloneSetup(new RabbitmqAdminController(service))
                .setControllerAdvice(new RabbitmqAdminExceptionHandler()).build();
    }

    @AfterEach
    void detenerManagementSimulado() {
        server.stop(0);
    }

    @Test
    void ejecutaLasSeisOperacionesConLosContratosExistentes() throws Exception {
        mvc.perform(post(BASE + "/queues").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nombre":"prueba.eft.cola"}
                                """))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.nombre").value("prueba.eft.cola"));
        mvc.perform(post(BASE + "/exchanges").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nombre":"prueba.eft.exchange","tipo":"direct"}
                                """))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.tipo").value("direct"));
        mvc.perform(post(BASE + "/bindings").contentType(MediaType.APPLICATION_JSON).content(BINDING))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.routingKey").value("eft/a"));
        upstreamBody = """
                [{"routing_key":"eft/a","arguments":{"extra":"valor"},"properties_key":"otro"},
                 {"routing_key":"eft/a","arguments":{},"properties_key":"eft%2Fa"},
                 {"routing_key":"otra","arguments":{},"properties_key":"otra"}]
                """;
        mvc.perform(delete(BASE + "/bindings").contentType(MediaType.APPLICATION_JSON).content(BINDING))
                .andExpect(status().isOk()).andExpect(jsonPath("$.routingKey").value("eft/a"));
        mvc.perform(delete(BASE + "/queues/prueba.eft.cola")).andExpect(status().isOk());
        mvc.perform(delete(BASE + "/exchanges/prueba.eft.exchange")).andExpect(status().isOk());

        var calls = llamadas();
        assertEquals(List.of("PUT " + QUEUE, "PUT " + EXCHANGE, "POST " + PAIR, "GET " + PAIR,
                "DELETE " + PAIR + "/eft%252Fa", "DELETE " + QUEUE + "?if-empty=true&if-unused=true",
                "DELETE " + EXCHANGE + "?if-unused=true"), calls.stream().map(Request::line).toList());
        assertTrue(calls.get(0).body().contains("\"durable\":true"));
        assertTrue(calls.get(1).body().contains("\"type\":\"direct\""));
        assertTrue(calls.get(2).body().contains("\"routing_key\":\"eft/a\""));
    }

    @Test
    void codificaNombresConCaracteresReservadosComoUnSoloSegmento() throws Exception {
        mvc.perform(post(BASE + "/queues").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nombre":"prueba.eft.cola /#%"}
                                """))
                .andExpect(status().isCreated());
        assertEquals("PUT " + QUEUE + "%20%2F%23%25", llamadas().get(0).line());
    }

    @Test
    void rechazaTodasLasEscriturasProtegidasAntesDeContactarManagement() throws Exception {
        mvc.perform(post(BASE + "/queues").contentType(MediaType.APPLICATION_JSON)
                .content("{\"nombre\":\"pedidos.auditoria\"}")).andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/exchanges").contentType(MediaType.APPLICATION_JSON)
                .content("{\"nombre\":\"pedidos.direct\",\"tipo\":\"direct\"}")).andExpect(status().isForbidden());
        mvc.perform(delete(BASE + "/queues/pedidos.auditoria")).andExpect(status().isForbidden());
        mvc.perform(delete(BASE + "/exchanges/pedidos.direct")).andExpect(status().isForbidden());
        for (String body : List.of(BINDING.replace("prueba.eft.exchange", "pedidos.direct"),
                BINDING.replace("prueba.eft.cola", "pedidos.auditoria"))) {
            mvc.perform(post(BASE + "/bindings").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isForbidden());
            mvc.perform(delete(BASE + "/bindings").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isForbidden());
        }
        assertTrue(llamadas().isEmpty());
    }

    @Test
    void camposAusentesInvalidosYJsonMalformadoDevuelven400() throws Exception {
        mvc.perform(post(BASE + "/queues").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(BASE + "/queues").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest());
        for (String body : List.of("{\"nombre\":\"prueba.eft.exchange\"}",
                "{\"nombre\":\"prueba.eft.exchange\",\"tipo\":\"headers\"}")) {
            mvc.perform(post(BASE + "/exchanges").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        String sinClave = "{\"exchange\":\"prueba.eft.exchange\",\"cola\":\"prueba.eft.cola\"}";
        mvc.perform(post(BASE + "/bindings").contentType(MediaType.APPLICATION_JSON).content(sinClave))
                .andExpect(status().isBadRequest());
        mvc.perform(delete(BASE + "/bindings").contentType(MediaType.APPLICATION_JSON).content(sinClave))
                .andExpect(status().isBadRequest());
        assertTrue(llamadas().isEmpty());
    }

    @Test
    void bindingInexistenteConArgumentosVaciosDevuelve404SinDelete() throws Exception {
        upstreamBody = """
                [{"routing_key":"eft/a","arguments":{"extra":true},"properties_key":"con-argumentos"}]
                """;
        mvc.perform(delete(BASE + "/bindings").contentType(MediaType.APPLICATION_JSON).content(BINDING))
                .andExpect(status().isNotFound());
        assertEquals(List.of("GET " + PAIR), llamadas().stream().map(Request::line).toList());
    }

    @Test
    void claveVaciaValidaUsaIdentificadorDevueltoPorManagement() throws Exception {
        upstreamBody = """
                [{"routing_key":"","arguments":{},"properties_key":"~"}]
                """;
        mvc.perform(delete(BASE + "/bindings").contentType(MediaType.APPLICATION_JSON)
                        .content(BINDING.replace("eft/a", "")))
                .andExpect(status().isOk());
        assertEquals(List.of("GET " + PAIR, "DELETE " + PAIR + "/~"),
                llamadas().stream().map(Request::line).toList());
    }

    @Test
    void traduceErroresDeManagementSinCopiarDetalles() throws Exception {
        for (int[] status : new int[][] {{404, 404}, {409, 409}, {412, 409}, {400, 409}, {401, 503}, {500, 503}}) {
            upstreamStatus = status[0];
            upstreamBody = "{\"reason\":\"queue prueba.eft.cola not empty: detalle-interno\"}";
            mvc.perform(delete(BASE + "/queues/prueba.eft.cola"))
                    .andExpect(status().is(status[1]))
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(content().string(not(containsString("detalle-interno"))));
        }
    }

    @Test
    void respuestaDeListadoInvalidaDevuelve503SinDelete() throws Exception {
        upstreamBody = "{\"detalle\":\"interno\"}";
        mvc.perform(delete(BASE + "/bindings").contentType(MediaType.APPLICATION_JSON).content(BINDING))
                .andExpect(status().isServiceUnavailable());
        assertEquals(List.of("GET " + PAIR), llamadas().stream().map(Request::line).toList());
    }

    private List<Request> llamadas() {
        synchronized (requests) {
            return List.copyOf(requests);
        }
    }

    private record Request(String method, String target, String body) {
        String line() {
            return method + " " + target;
        }
    }
}
