package cl.duoc.pedidos360;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
		"ENTRA_JWT_ISSUER_URI=https://issuer.example.invalid/eft",
		"ENTRA_JWT_AUDIENCE=api://pedidos360-eft"
})
class Pedidos360ApplicationTests {

	@Test
	void contextLoads() {
	}

}
