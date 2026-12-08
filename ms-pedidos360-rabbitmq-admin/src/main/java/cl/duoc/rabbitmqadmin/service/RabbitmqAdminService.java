package cl.duoc.rabbitmqadmin.service;

import cl.duoc.rabbitmqadmin.dto.RabbitmqMonitor;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriUtils;

@Service
public class RabbitmqAdminService {

    private final RestClient restClient;
    private final String vhostCodificado;

    public RabbitmqAdminService(
            @Value("${rabbitmq.management.url}") String url,
            @Value("${rabbitmq.management.username}") String username,
            @Value("${rabbitmq.management.password}") String password,
            @Value("${rabbitmq.management.vhost}") String vhost) {
        if (vhost == null || vhost.isBlank()) {
            throw new IllegalArgumentException("El vhost RabbitMQ es obligatorio");
        }
        this.vhostCodificado = segmento(vhost);

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        var requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(3));

        this.restClient = RestClient.builder()
                .baseUrl(url)
                .requestFactory(requestFactory)
                .defaultHeaders(headers -> headers.setBasicAuth(username, password, StandardCharsets.UTF_8))
                .build();
    }

    public RabbitmqMonitor monitor() {
        return new RabbitmqMonitorReader(restClient, vhostCodificado).read();
    }

    public void crearCola(String nombre) {
        validarRecursoDePrueba(nombre);
        restClient.put().uri(URI.create(rutaCola(nombre)))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("durable", true, "auto_delete", false, "arguments", Map.of()))
                .retrieve().toBodilessEntity();
    }

    public void crearExchange(String nombre, String tipo) {
        validarRecursoDePrueba(nombre);
        if (!"direct".equals(tipo) && !"topic".equals(tipo) && !"fanout".equals(tipo)) {
            throw new IllegalArgumentException("El tipo debe ser direct, topic o fanout");
        }
        restClient.put().uri(URI.create(rutaExchange(nombre)))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("type", tipo, "durable", true, "auto_delete", false,
                        "internal", false, "arguments", Map.of()))
                .retrieve().toBodilessEntity();
    }

    public void eliminarExchange(String nombre) {
        validarRecursoDePrueba(nombre);
        restClient.delete().uri(URI.create(rutaExchange(nombre) + "?if-unused=true"))
                .retrieve().toBodilessEntity();
    }

    public void crearBinding(String exchange, String cola, String routingKey) {
        validarBinding(exchange, cola, routingKey);
        restClient.post().uri(URI.create(rutaBindings(exchange, cola)))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("routing_key", routingKey, "arguments", Map.of()))
                .retrieve().toBodilessEntity();
    }

    public void eliminarBinding(String exchange, String cola, String routingKey) {
        validarBinding(exchange, cola, routingKey);
        String ruta = rutaBindings(exchange, cola);
        BindingManagement[] bindings = restClient.get().uri(URI.create(ruta))
                .retrieve().body(BindingManagement[].class);
        if (bindings == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        BindingManagement binding = Arrays.stream(bindings)
                .filter(candidato -> candidato != null && routingKey.equals(candidato.routingKey())
                        && candidato.arguments() != null && candidato.arguments().isEmpty())
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (binding.propertiesKey() == null || binding.propertiesKey().isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }

        // Management interpreta el identificador después de decodificar el segmento HTTP.
        restClient.delete().uri(URI.create(ruta + "/" + segmento(binding.propertiesKey())))
                .retrieve().toBodilessEntity();
    }

    public void eliminarCola(String nombre) {
        validarRecursoDePrueba(nombre);
        restClient.delete().uri(URI.create(rutaCola(nombre) + "?if-empty=true&if-unused=true"))
                .retrieve().toBodilessEntity();
    }

    private String rutaCola(String nombre) {
        return "/api/queues/" + vhostCodificado + "/" + segmento(nombre);
    }

    private String rutaExchange(String nombre) {
        return "/api/exchanges/" + vhostCodificado + "/" + segmento(nombre);
    }

    private String rutaBindings(String exchange, String cola) {
        return "/api/bindings/" + vhostCodificado + "/e/" + segmento(exchange) + "/q/" + segmento(cola);
    }

    private static String segmento(String valor) {
        if (".".equals(valor) || "..".equals(valor)) {
            return valor.replace(".", "%2E");
        }
        return UriUtils.encodePathSegment(valor, StandardCharsets.UTF_8);
    }

    private void validarBinding(String exchange, String cola, String routingKey) {
        validarRecursoDePrueba(exchange);
        validarRecursoDePrueba(cola);
        // RabbitMQ admite la clave vacía. El campo debe estar presente.
        if (routingKey == null || routingKey.getBytes(StandardCharsets.UTF_8).length > 255) {
            throw new IllegalArgumentException("La routing key es obligatoria y admite hasta 255 bytes");
        }
    }

    private void validarRecursoDePrueba(String nombre) {
        if (nombre == null || nombre.isBlank() || nombre.getBytes(StandardCharsets.UTF_8).length > 255) {
            throw new IllegalArgumentException("El nombre es obligatorio y admite hasta 255 bytes");
        }
        if (!nombre.startsWith("prueba.")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    private record BindingManagement(
            @JsonProperty("routing_key") String routingKey,
            Map<String, Object> arguments,
            @JsonProperty("properties_key") String propertiesKey) {
    }
}
