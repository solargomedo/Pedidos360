package cl.duoc.pedidos360.config;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.util.Assert;

@Configuration
@EnableWebSecurity
public class SecurityConfig {
    private static final String PRODUCTOS = "/api/catalog/productos";

    @Bean
    SecurityFilterChain catalogSecurity(HttpSecurity http,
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
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, PRODUCTOS, PRODUCTOS + "/{id}")
                        .hasAnyRole("Admin", "Operador", "Cliente")
                        .requestMatchers(HttpMethod.HEAD, PRODUCTOS, PRODUCTOS + "/{id}")
                        .hasAnyRole("Admin", "Operador", "Cliente")
                        .requestMatchers(HttpMethod.POST, PRODUCTOS).hasRole("Admin")
                        .requestMatchers(HttpMethod.PUT, PRODUCTOS + "/{id}").hasRole("Admin")
                        .requestMatchers(HttpMethod.DELETE, PRODUCTOS + "/{id}").hasRole("Admin")
                        .requestMatchers(HttpMethod.PATCH, PRODUCTOS + "/{id}/stock").hasAnyRole("Admin", "Operador")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(resource -> resource.jwt(jwt -> jwt.jwtAuthenticationConverter(converter)))
                .build();
    }
}
