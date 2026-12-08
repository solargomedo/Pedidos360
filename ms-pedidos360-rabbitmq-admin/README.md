# RabbitMQ Admin

El servicio escucha en el puerto 8083 y requiere un access token JWT de Azure
Entra ID con rol `Admin`. Accede a RabbitMQ Management mediante Basic Auth en
el vhost configurado. El monitor es de solo lectura. Las seis operaciones de
escritura requieren el prefijo `prueba.` en el nombre del recurso, incluido
cada extremo de un binding.

Para compilar y probar, ejecutar `mvn clean verify` desde el módulo. Las
pruebas usan Management simulado y claves de firma JWT generadas en memoria,
con un servidor JWKS local. Para iniciar con `mvn spring-boot:run`, configurar
`ENTRA_JWT_ISSUER_URI`, `ENTRA_JWT_AUDIENCE`, `RABBITMQ_MANAGEMENT_URL`,
`RABBITMQ_MANAGEMENT_USERNAME`, `RABBITMQ_PASSWORD` y
`RABBITMQ_MANAGEMENT_VHOST` en el entorno.

## Demostración EFT

Usar una instancia del administrador apuntando a un vhost de pruebas y un
token vigente con rol `Admin`. Enviar `Authorization: Bearer <token>` en
cada solicitud y `Content-Type: application/json` cuando haya cuerpo, también
en `DELETE /bindings`. Usar un sufijo único por ensayo, como `r01` en el
ejemplo. La ruta base es `/api/admin/rabbitmq`.

| Paso | Método y ruta relativa | Cuerpo JSON | Verificación |
|---|---|---|---|
| 1 | `POST /queues` | `{"nombre":"prueba.eft.r01.cola"}` | `201` y cola durable presente. |
| 2 | `POST /exchanges` | `{"nombre":"prueba.eft.r01.exchange","tipo":"direct"}` | `201` y exchange de tipo `direct` presente. |
| 3 | `POST /bindings` | `{"exchange":"prueba.eft.r01.exchange","cola":"prueba.eft.r01.cola","routingKey":"eft.r01"}` | `201` y binding presente entre ambos recursos, con argumentos vacíos. |
| 4 | `DELETE /bindings` | `{"exchange":"prueba.eft.r01.exchange","cola":"prueba.eft.r01.cola","routingKey":"eft.r01"}` | `200` y binding ausente con ambos recursos todavía presentes. |
| 5 | `DELETE /queues/prueba.eft.r01.cola` | Sin cuerpo | `200` y cola ausente. Debe estar vacía y sin consumidores. |
| 6 | `DELETE /exchanges/prueba.eft.r01.exchange` | Sin cuerpo | `200` y exchange ausente. Debe estar sin uso. |

Después de los pasos 3 y 4, consultar en Management
`GET /api/bindings/{vhostCodificado}/e/prueba.eft.r01.exchange/q/prueba.eft.r01.cola`
o revisar los bindings del exchange en la interfaz de Management. Registrar
que la fila con clave `eft.r01` y argumentos vacíos aparece después de crear
el binding y desaparece después de eliminarlo. Comprobar que la cola y el
exchange siguen presentes antes de continuar con los pasos 5 y 6. Una
segunda solicitud de borrado del mismo binding devuelve `404`. El monitor
de Pedidos360 se concentra en la topología productiva.

El administrador consulta el par exchange–cola para obtener el
`properties_key` del binding antes de borrarlo. Las respuestas de error
usan `application/problem+json` en las operaciones administrativas.
`400` indica solicitud inválida, `403` indica escritura sobre un recurso
protegido, `404` indica recurso inexistente, `409` indica conflicto con
el estado del recurso y `503` indica un fallo de Management. Guardar
para la defensa los códigos HTTP y el estado observado en el broker. Mantener
los tokens y las credenciales fuera de las capturas.
