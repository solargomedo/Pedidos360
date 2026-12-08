# Administrador Kafka · herramienta independiente

Microservicio independiente con Java 17 y Spring Boot 4.1.1. Administra tópicos
mediante un único Kafka AdminClient con cierre al apagar y timeout configurable.
No necesita Orders, RabbitMQ, PostgreSQL ni conexión directa a ZooKeeper.
El arranque del servicio no ejecuta operaciones de escritura en Kafka.

## Ejecución desde Git Bash

Desde la raíz del repositorio:

```bash
cd ms-pedidos360-kafka-admin
mvn verify
# Exportar ENTRA_JWT_ISSUER_URI y ENTRA_JWT_AUDIENCE con la configuración existente.
KAFKA_BOOTSTRAP_SERVERS=localhost:19092,localhost:19093,localhost:19094 mvn spring-boot:run
```

API: `http://localhost:8084/api/admin/kafka/topics`. Requiere Maven y JDK 17.
Variables: `PORT` (8084), `SERVER_ADDRESS` (127.0.0.1),
`KAFKA_BOOTSTRAP_SERVERS` (los tres listeners externos anteriores) y
`KAFKA_ADMIN_TIMEOUT_MS` (10000, positivo). El puerto 8084 debe estar libre.

## EC2 Backend

El [Dockerfile](Dockerfile) construye el JAR con Java 17 y lo ejecuta con un
usuario sin privilegios. El [Compose complementario](../infra/aws/compose.kafka-admin.yaml)
se puede ejecutar como proyecto separado. Desde la raíz del repositorio en Backend,
con las variables de Entra ya configuradas:

```bash
docker compose -p pedidos360-kafka-admin -f infra/aws/compose.kafka-admin.yaml config --quiet
docker compose -p pedidos360-kafka-admin -f infra/aws/compose.kafka-admin.yaml up -d --build kafka-admin
```

El puerto se publica en `127.0.0.1:8084` del host. El Compose usa por defecto
`172.31.4.38:19092,172.31.4.38:19093,172.31.4.38:19094`. Se puede sustituir
la lista completa con `KAFKA_BOOTSTRAP_SERVERS`. Desde Backend deben ser
alcanzables tanto estos puertos como las direcciones que los brokers de MQ1
devuelven en sus metadatos mediante `advertised.listeners`.

## Seguridad

Configurar `ENTRA_JWT_ISSUER_URI` y `ENTRA_JWT_AUDIENCE` con el emisor y la audiencia
de la API de Pedidos360 en Entra. Todas las operaciones requieren un access token
Bearer válido con el claim `roles` que incluya `Admin`. Las solicitudes sin
autenticación válida reciben 401. Un usuario autenticado sin ese rol recibe 403.
Backend necesita acceso a los metadatos y a las claves públicas del emisor.

## Endpoints

| Método | Ruta relativa | Respuesta exitosa |
|---|---|---|
| POST | `/` | 201 y cabecera Location |
| GET | `/` | 200, nombres de tópicos no internos |
| GET | `/{nombre}` | 200, particiones, líder, réplicas e ISR |
| GET | `/{nombre}/configs` | 200, valores efectivos, origen y atributos |
| PATCH | `/{nombre}/configs` | 200, sin cuerpo |
| DELETE | `/{nombre}/configs/{clave}` | 204, sin cuerpo |
| DELETE | `/{nombre}` | 204, sin cuerpo |

Para las rutas raíz usar exactamente `/api/admin/kafka/topics` sin barra final.

POST recibe:

```json
{
  "nombre": "prueba.ep5",
  "particiones": 3,
  "factorReplicacion": 3,
  "configuraciones": {
    "cleanup.policy": "delete",
    "retention.ms": "604800000",
    "retention.bytes": "268435456",
    "min.insync.replicas": "2"
  }
}
```

`configuraciones` es opcional al crear; si no se envía se aplican los defaults
del broker. Nombres válidos: 1–249 caracteres alfanuméricos, punto, guion o
guion bajo, excepto `.` y `..`. Particiones y replicación deben ser positivas;
la replicación no puede superar el número de brokers disponibles.

PATCH recibe únicamente las propiedades que se quieren establecer:

```json
{"configuraciones":{"retention.ms":"3600000"}}
```

El mapa debe ser no vacío y sus claves y valores no pueden ser nulos ni blancos.
Kafka valida las configuraciones admitidas y sus valores. La actualización usa
`incrementalAlterConfigs` con SET: conserva las propiedades omitidas; no cambia
el número de particiones ni la replicación. Los valores sensibles consultados
se devuelven como null.

`DELETE /api/admin/kafka/topics/prueba.ep5/configs/retention.ms` elimina el
valor explícito con `incrementalAlterConfigs` y la operación `DELETE`. La clave
se envía en la ruta y la solicitud no lleva cuerpo. Consultar luego
`GET /api/admin/kafka/topics/prueba.ep5/configs` para comprobar el origen y valor
heredados. `pedidos.eventos` y `pedidos.analitica` son de solo lectura en esta API.

## Verificación de solo lectura

```bash
curl --fail-with-body -H "Authorization: Bearer ${ACCESS_TOKEN}" \
  http://localhost:8084/api/admin/kafka/topics
curl --fail-with-body -H "Authorization: Bearer ${ACCESS_TOKEN}" \
  http://localhost:8084/api/admin/kafka/topics/pedidos.eventos/configs
```

Las pruebas automatizadas simulan AdminClient y el decodificador JWT. La defensa
con un broker real puede usar un tópico temporal. Crear el tópico, consultar su
configuración, ejecutar PATCH, consultar el cambio, ejecutar DELETE sobre la
clave modificada, comprobar el valor heredado y finalmente eliminar el tópico.

## Errores

Formato `application/problem+json`: 400 solicitud/configuración inválida, 403
escritura sobre tópico protegido, 404 recurso o tópico inexistente, 409 tópico duplicado, 503 error transitorio Kafka,
504 timeout y 500 fallo inesperado. Los detalles técnicos quedan en logs.
Con brokers inaccesibles puede agotarse el timeout y devolverse 504. Ante un
timeout de escritura, consultar el estado antes de repetir: Kafka podría haber
completado la operación. DELETE confirma aceptación del broker; la eliminación
y propagación de metadatos pueden terminar después.
