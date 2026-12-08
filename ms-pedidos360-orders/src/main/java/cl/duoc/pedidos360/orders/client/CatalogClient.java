package cl.duoc.pedidos360.orders.client;

import java.net.http.HttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

@Component
public class CatalogClient {

    private final RestClient restClient;

    public CatalogClient(@Value("${catalog.service.url}") String catalogServiceUrl) {
        var http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        this.restClient = RestClient.builder()
                .baseUrl(catalogServiceUrl)
                .requestFactory(new JdkClientHttpRequestFactory(http))
                .build();
    }

    public void descontarStock(Long productoId, Integer cantidad) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt) || !jwt.isAuthenticated()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        restClient.patch()
                .uri("/api/catalog/productos/{id}/stock?cantidad={cantidad}", productoId, cantidad)
                .headers(headers -> headers.setBearerAuth(jwt.getToken().getTokenValue()))
                .retrieve()
                .onStatus(HttpStatusCode::is3xxRedirection, (request, response) -> {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Redirección inesperada de Catalog");
                })
                .onStatus(status -> status.value() == 401 || status.value() == 403, (request, response) -> {
                    throw new ResponseStatusException(response.getStatusCode(),
                            "Catalog rechazó la autenticación o autorización del descuento de stock");
                })
                .onStatus(HttpStatusCode::is4xxClientError, (request, response) -> {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "No fue posible descontar stock: stock insuficiente o cantidad inválida");
                })
                .toBodilessEntity();
    }
}
