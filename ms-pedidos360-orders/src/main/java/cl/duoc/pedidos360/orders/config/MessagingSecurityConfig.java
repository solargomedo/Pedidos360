package cl.duoc.pedidos360.orders.config;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.util.Assert;

@org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
@Configuration
public class MessagingSecurityConfig {
    private static final String PEDIDOS = "/api/orders";
    private static final String[] CONSULTAS = {PEDIDOS, PEDIDOS + "/{id}", PEDIDOS + "/analitica",
            PEDIDOS + "/seguimiento/{id}"};

    @Bean
    SecurityFilterChain ordersSecurity(HttpSecurity http,
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer,
            @Value("${spring.security.oauth2.resourceserver.jwt.audiences}") String audience) throws Exception {
        Assert.hasText(issuer, "Definir ENTRA_JWT_ISSUER_URI");
        Assert.hasText(audience, "Definir ENTRA_JWT_AUDIENCE");
        var roles = new JwtGrantedAuthoritiesConverter();
        roles.setAuthoritiesClaimName("roles");
        roles.setAuthorityPrefix("ROLE_");
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(roles);
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/orders/messaging/events").hasRole("Admin")
                        .requestMatchers("/api/orders/messaging", "/api/orders/messaging/**").denyAll()
                        .requestMatchers(HttpMethod.POST, PEDIDOS).hasAnyRole("Cliente", "Operador", "Admin")
                        .requestMatchers(HttpMethod.GET, CONSULTAS).hasAnyRole("Admin", "Operador")
                        .requestMatchers(HttpMethod.HEAD, CONSULTAS).hasAnyRole("Admin", "Operador")
                        .requestMatchers(HttpMethod.PUT, PEDIDOS + "/{id}").hasAnyRole("Admin", "Operador")
                        .requestMatchers(HttpMethod.PATCH, PEDIDOS + "/{id}/estado").hasAnyRole("Admin", "Operador")
                        .requestMatchers(HttpMethod.DELETE, PEDIDOS + "/{id}").hasAnyRole("Admin", "Operador")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(r -> r.jwt(j -> j.jwtAuthenticationConverter(converter)))
                .build();
    }
}
