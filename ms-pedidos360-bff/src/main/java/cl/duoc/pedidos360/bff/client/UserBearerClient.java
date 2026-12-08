package cl.duoc.pedidos360.bff.client;

import java.net.http.HttpClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

final class UserBearerClient {
    private UserBearerClient() {
    }

    static RestClient.Builder builder(String baseUrl) {
        var http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        return RestClient.builder().baseUrl(baseUrl)
                .requestFactory(new JdkClientHttpRequestFactory(http))
                .defaultStatusHandler(HttpStatusCode::is3xxRedirection, (request, response) -> {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Redirección inesperada del servicio interno");
                })
                .requestInterceptor((request, body, execution) -> {
                    var authentication = SecurityContextHolder.getContext().getAuthentication();
                    if (!(authentication instanceof JwtAuthenticationToken jwt) || !jwt.isAuthenticated()) {
                        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
                    }
                    request.getHeaders().setBearerAuth(jwt.getToken().getTokenValue());
                    return execution.execute(request, body);
                });
    }
}
