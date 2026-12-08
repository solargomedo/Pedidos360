package cl.duoc.pedidos360.bff.config;

import java.util.List;
import jakarta.servlet.DispatcherType;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.DelegatingJwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.util.Assert;

@Configuration
public class SecurityConfig {
    private static final String ORDERS = "/api/bff/orders";
    private static final String CATALOG = "/api/bff/catalog";
    private static final String[] ORDER_READS = {ORDERS, ORDERS + "/{id}", ORDERS + "/analitica",
            ORDERS + "/seguimiento/{id}"};
    private static final String[] RABBITMQ_READS = {"/api/bff/rabbitmq/monitor", "/api/bff/rabbitmq/events"};

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer,
            @Value("${spring.security.oauth2.resourceserver.jwt.audiences}") String audience) throws Exception {
        Assert.hasText(issuer, "Definir ENTRA_JWT_ISSUER_URI");
        Assert.hasText(audience, "Definir ENTRA_JWT_AUDIENCE");
        return http
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, RABBITMQ_READS).hasRole("Admin")
                        .requestMatchers(HttpMethod.HEAD, RABBITMQ_READS).hasRole("Admin")
                        .requestMatchers(HttpMethod.POST, ORDERS).hasAnyRole("Cliente", "Operador", "Admin")
                        .requestMatchers(HttpMethod.GET, ORDER_READS).hasAnyRole("Admin", "Operador")
                        .requestMatchers(HttpMethod.HEAD, ORDER_READS).hasAnyRole("Admin", "Operador")
                        .requestMatchers(HttpMethod.PUT, ORDERS + "/{id}").hasAnyRole("Admin", "Operador")
                        .requestMatchers(HttpMethod.PATCH, ORDERS + "/{id}/estado").hasAnyRole("Admin", "Operador")
                        .requestMatchers(HttpMethod.DELETE, ORDERS + "/{id}").hasAnyRole("Admin", "Operador")
                        .requestMatchers(HttpMethod.GET, CATALOG, CATALOG + "/{id}")
                        .hasAnyRole("Admin", "Operador", "Cliente")
                        .requestMatchers(HttpMethod.HEAD, CATALOG, CATALOG + "/{id}")
                        .hasAnyRole("Admin", "Operador", "Cliente")
                        .requestMatchers(HttpMethod.POST, CATALOG).hasRole("Admin")
                        .requestMatchers(HttpMethod.PUT, CATALOG + "/{id}").hasRole("Admin")
                        .requestMatchers(HttpMethod.DELETE, CATALOG + "/{id}").hasRole("Admin")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter())))
                .build();
    }

  @Bean
public UrlBasedCorsConfigurationSource corsConfigurationSource() {
    CorsConfiguration configuration = new CorsConfiguration();

    configuration.setAllowedOrigins(List.of(
            "http://localhost:4200",
            "https://solargomedo.github.io"
    ));

    configuration.setAllowedMethods(
            List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));

    configuration.setAllowedHeaders(
            List.of("Authorization", "Content-Type"));

    // El filtro CORS resuelve el preflight antes de la autenticacion JWT.
    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", configuration);

    return source;
}

    private JwtAuthenticationConverter jwtAuthenticationConverter() {

        JwtGrantedAuthoritiesConverter scopes =
                new JwtGrantedAuthoritiesConverter();
        scopes.setAuthoritiesClaimName("scp");
        scopes.setAuthorityPrefix("SCOPE_");

        JwtGrantedAuthoritiesConverter roles =
                new JwtGrantedAuthoritiesConverter();
        roles.setAuthoritiesClaimName("roles");
        roles.setAuthorityPrefix("ROLE_");

        JwtAuthenticationConverter converter =
                new JwtAuthenticationConverter();

        converter.setJwtGrantedAuthoritiesConverter(
                new DelegatingJwtGrantedAuthoritiesConverter(scopes, roles));

        return converter;
    }
}
