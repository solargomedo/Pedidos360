package cl.duoc.kafkaadmin.config;

import cl.duoc.kafkaadmin.controller.KafkaAdminController;
import cl.duoc.kafkaadmin.service.KafkaAdminService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = KafkaAdminController.class, properties = {
        "ENTRA_JWT_ISSUER_URI=https://issuer.example.invalid/v2.0",
        "ENTRA_JWT_AUDIENCE=kafka-admin-test"
})
@Import(SecurityConfig.class)
class SecurityConfigTest {
    private static final String TOPICS = "/api/admin/kafka/topics";
    private static final String CONFIG = TOPICS + "/prueba.eft/configs/retention.ms";

    @Autowired MockMvc mvc;
    @MockitoBean JwtDecoder decoder;
    @MockitoBean KafkaAdminService service;

    @Test
    void adminPuedeLeerYRestablecerUnaConfiguracion() throws Exception {
        when(decoder.decode("admin-test")).thenReturn(token("admin-test", "Admin"));
        mvc.perform(get(TOPICS).header(HttpHeaders.AUTHORIZATION, "Bearer admin-test"))
                .andExpect(status().isOk());
        mvc.perform(delete(CONFIG).header(HttpHeaders.AUTHORIZATION, "Bearer admin-test"))
                .andExpect(status().isNoContent());
        verify(service).listar();
        verify(service).restablecerConfiguracion("prueba.eft", "retention.ms");
    }

    @Test
    void sinTokenDevuelve401() throws Exception {
        mvc.perform(get(TOPICS)).andExpect(status().isUnauthorized());
        mvc.perform(delete(CONFIG)).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void tokenRechazadoPorElDecoderDevuelve401() throws Exception {
        when(decoder.decode("invalid-test")).thenThrow(new BadJwtException("Token inválido"));
        mvc.perform(get(TOPICS).header(HttpHeaders.AUTHORIZATION, "Bearer invalid-test"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void rolOperadorDevuelve403() throws Exception {
        when(decoder.decode("operator-test")).thenReturn(token("operator-test", "Operador"));
        mvc.perform(get(TOPICS).header(HttpHeaders.AUTHORIZATION, "Bearer operator-test"))
                .andExpect(status().isForbidden());
        mvc.perform(delete(CONFIG).header(HttpHeaders.AUTHORIZATION, "Bearer operator-test"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    private Jwt token(String value, String role) {
        return Jwt.withTokenValue(value).header("alg", "RS256")
                .subject("usuario-prueba").claim("roles", List.of(role)).build();
    }
}
