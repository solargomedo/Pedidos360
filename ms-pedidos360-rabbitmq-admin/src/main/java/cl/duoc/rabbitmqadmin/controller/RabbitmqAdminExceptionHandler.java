package cl.duoc.rabbitmqadmin.controller;

import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestControllerAdvice(assignableTypes = RabbitmqAdminController.class)
public class RabbitmqAdminExceptionHandler {

    @ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class})
    public ProblemDetail solicitudInvalida() {
        return respuesta(HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail estado(ResponseStatusException error) {
        return respuesta(HttpStatus.valueOf(error.getStatusCode().value()));
    }

    @ExceptionHandler(RestClientException.class)
    public ProblemDetail errorManagement(RestClientException error) {
        if (!(error instanceof RestClientResponseException respuestaManagement)) {
            return respuesta(HttpStatus.SERVICE_UNAVAILABLE);
        }
        return respuesta(switch (respuestaManagement.getStatusCode().value()) {
            case 400 -> clasificarSolicitudRechazada(respuestaManagement);
            case 404 -> HttpStatus.NOT_FOUND;
            case 409, 412 -> HttpStatus.CONFLICT;
            default -> HttpStatus.SERVICE_UNAVAILABLE;
        });
    }

    private HttpStatus clasificarSolicitudRechazada(RestClientResponseException error) {
        // Management 4.x también comunica algunas precondiciones AMQP como HTTP 400.
        String motivo;
        try {
            JsonNode cuerpo = error.getResponseBodyAs(JsonNode.class);
            motivo = cuerpo == null ? "" : cuerpo.path("reason").asText("").toLowerCase(Locale.ROOT);
        } catch (RestClientException | IllegalStateException ignored) {
            return HttpStatus.BAD_REQUEST;
        }
        if (motivo.startsWith("406 ") || motivo.startsWith("precondition_failed")
                || motivo.startsWith("inequivalent arg")
                || motivo.startsWith("queue ") && (motivo.contains("not empty") || motivo.contains("in use"))
                || motivo.startsWith("exchange ") && motivo.contains("in use")) {
            return HttpStatus.CONFLICT;
        }
        if (motivo.startsWith("node ") && motivo.endsWith("could not be contacted")) {
            return HttpStatus.SERVICE_UNAVAILABLE;
        }
        return HttpStatus.BAD_REQUEST;
    }

    private ProblemDetail respuesta(HttpStatus status) {
        String detalle = switch (status) {
            case BAD_REQUEST -> "Solicitud administrativa inválida.";
            case FORBIDDEN -> "Las escrituras se permiten únicamente sobre recursos con prefijo prueba.";
            case NOT_FOUND -> "Recurso RabbitMQ no encontrado.";
            case CONFLICT -> "El estado del recurso impide completar la operación.";
            default -> "RabbitMQ Management no está disponible.";
        };
        return ProblemDetail.forStatusAndDetail(status, detalle);
    }
}
