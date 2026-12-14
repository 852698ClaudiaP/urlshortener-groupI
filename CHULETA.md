# CHULETA — dudas y respuestas (Alejandro Vives)

> Documento personal de repaso para la defensa. No forma parte del producto:
> no lo commitees salvo que el equipo quiera incluirlo en el zip.

Repositorio: `urlshortener-groupI`
Features propias: **0008 URL Analytics** y **0009 URL Accessibility Validation**
Fecha de referencia: defensa 7–11 diciembre, presentación 10 diciembre.

---

## 1. Reglas del proyecto que hay que saber de memoria

- Producto = Spring Boot + `docker compose` (PostgreSQL + 2 réplicas + nginx en `:8080`).
- Presupuesto de features: **Σ pesos = 84**; al menos 4 grown y 2 event-coupled.
- Peso → nivel esperado:

| Peso | Nivel esperado | Qué exige |
|---|---|---|
| 5 | 1 | síncrono, en proceso |
| 8 | 2 | async / hilos / `@Async`, no durable |
| 13 | 3 | **evento nuevo** consumido por otro módulo |
| 21 | 4 | broker externo (RabbitMQ, etc.) |

- Nota de una feature:
  - **Correctness** 0 o 5 (tests propios + CI verde).
  - **Scalability** 0–3.5 según nivel entregado frente al esperado.
  - **Engineering** 0 / 0.75 / 1.5:
    - puertas duras: AI disclosure + `./gradlew check`;
    - después: ADR + `ModularityTests`.
  - Fórmula si entregas menos nivel: `(entregado − 1) / (esperado − 1) × 3.5`.
- Nota global: Features 50 %, Arquitectura 20 %, Tecnologías 10 %, IA 10 %, Defensa 10 %.
- Un `k` personal modula la nota (ownership, oral, integración, peer review, labs).

---

## 2. Mis dos features, en una tabla

| Feature | Peso | Nivel esperado | Nivel entregado | Nota |
|---|---|---|---|---|
| 0008 URL Analytics | 13 | 3 | **3** (evento nuevo + consumo async + read model) | **10 / 10** |
| 0009 URL Accessibility | 8 | 2 | **2** (asíncrono) | **10 / 10** |

- 0008: 5 (correctness) + 3.5 (scalability) + 1.5 (engineering).
- 0009: 5 (correctness) + 3.5 (scalability) + 1.5 (engineering) = **10**.

---

## 3. 0008 en una frase

`links` avisa con eventos de que un enlace se creó o se visitó; `analytics` escucha,
lleva su propia contabilidad en PostgreSQL y responde `GET /api/stats/{hash}`.

```
Navegador
   │ POST /api/link        │ GET /{hash}          │ GET /api/stats/{hash}
   ▼                       ▼                      ▼
┌─────────────┐  evento  ┌──────────────┐   lee/escribe   ┌────────────┐
│   links     │ ───────► │  analytics   │ ──────────────► │ PostgreSQL │
└─────────────┘          └──────────────┘                 └────────────┘
```

`links` **no** calcula estadísticas. `analytics` **no** crea enlaces ni redirige.
Se hablan solo por eventos; nunca hay una llamada directa entre módulos.

---

## 4. Capas: `domain`, `application`, `adapters`

`application` **no** es “toda la aplicación”: es la capa de casos de uso **dentro de cada módulo**.

| Capa | Qué es | En `links` | En `analytics` |
|---|---|---|---|
| `domain` | Modelo puro | `ShortUrl` | `LinkStats` |
| `application` | Casos de uso + puertos | `LinkService`, `CreateShortUrl`, `RedirectShortUrl`, `UrlValidator`, `ShortUrlStore` | `LinkStatsService`, `LinkStatsPorts` |
| `adapters` | Conexión con el exterior | web (`LinkController`), persistencia, validación | eventos (`LinkStatsListener`), web (`AnalyticsController`), persistencia, scheduling |

### Puertos y services

> El service **implementa** los puertos **primarios** y **usa** los **secundarios**.

| Puerto | Tipo | Lo implementa | Lo usa |
|---|---|---|---|
| `GetLinkStats` | primario | `LinkStatsService` | `AnalyticsController` |
| `UpdateLinkStats` | primario | `LinkStatsService` | `LinkStatsListener` |
| `PruneProcessedClickEvents` | primario | `LinkStatsService` | `ProcessedClickEventPruner` |
| `LinkStatsStore` | secundario | `JpaLinkStatsStore` | `LinkStatsService` |

- Puerto = interfaz/contrato. No es el endpoint HTTP.
- Adaptador = implementación concreta (HTTP, JPA, eventos).
- `@PrimaryPort` / `@SecondaryPort` son marcadores de jMolecules; **no** hacen inyección.
- Spring inyecta por tipo: donde se pide `GetLinkStats`, mete `LinkStatsService`;
  donde se pide `LinkStatsStore`, mete `JpaLinkStatsStore`.

---

## 5. Los eventos de 0008

Un redirect publica **dos** eventos:

1. `ClickLoggedEvent` (evento semilla del módulo `clicks`): “alguien hizo click”.
   → analytics lo usa para `totalClicks`.
2. `LinkVisitedAnalyticsEvent` (evento **nuevo** de la feature): “alguien hizo click,
   este es su token anónimo y la hora”.
   → analytics lo usa para `lastClick`, `uniqueVisitors` y ventana de 60 s.

¿Por qué dos? Para no cambiar el contrato de `clicks` y para no contar dos veces:
**solo `onClick` incrementa `totalClicks`**; `onVisited` no lo toca.

### Token del visitante

`LinkController.extractVisitorToken`:

1. Primer valor de `X-Forwarded-For`; si no, `remoteAddr`; si no, `"unknown"`.
2. SHA-256 → 64 caracteres hex.
3. Nginx añade `X-Forwarded-For $proxy_add_x_forwarded_for`, así que en Compose llega la IP del cliente.

No se guarda la IP; se guarda el hash (pseudónimo estable).

---

## 6. Flujo función por función de `LinkVisitedAnalyticsEvent`

```
Evento
  │
  ▼
LinkStatsListener.onVisited(event)          [adapter events]
  │  updateLinkStats (puerto primario)
  ▼
LinkStatsService.onVisited(event)           [application, @Transactional]
  │  store (puerto secundario)
  ▼
JpaLinkStatsStore.recordVisit(...)          [adapter persistence]
  │
  ├─ 1. processed.existsById(eventId)       → SELECT; si existe, return
  ├─ 2. processed.insert(eventId, now)      → INSERT processed_click_event
  ├─ 3. repository.upsertLastClick(...)     → INSERT ... ON CONFLICT (máximo)
  ├─ 4. uniqueVisitors.upsertVisitor(...)   → INSERT ... ON CONFLICT (no-op)
  └─ 5. clickWindow.insert(...)             → INSERT link_click_window
  │
  ▼
COMMIT (todo junto)
```

- `@ApplicationModuleListener` = `@Async` + `@Transactional(REQUIRES_NEW)` + `@TransactionalEventListener`.
  Es decir: otro hilo, transacción propia, después del commit del publicador.
- Si las cinco operaciones van bien → commit. Si una falla → rollback y Modulith reintenta.
- `processedAt` = hora de procesamiento; `occurredAt` = hora real del click.

### Ejemplo numérico

Estado inicial de `abc123`: `totalClicks=2`, `lastClick=12:00:10`, visitante `T1`, 2 filas de ventana.

Llega evento `e-777` (hash `abc123`, token `T1`, hora `12:00:20`):

| Paso | Resultado |
|---|---|
| exists | false |
| insert processed | + `e-777` |
| upsert lastClick | `lastClick = 12:00:20` |
| upsert visitor | conflicto `abc123:T1` → no-op |
| insert window | + fila `12:00:20` |

`totalClicks` sigue en 2: lo actualiza el otro evento.

Si se reentrega `e-777`: `existsById` → true → no se escribe nada.

### 6.1 `@ApplicationModuleListener`: asíncrono y después del commit

Verificado en el jar de Spring Modulith **2.0.7** que usa el proyecto. La anotación es una
meta-anotación, es decir, equivale a poner las tres a la vez:

```kotlin
@Async
@Transactional(propagation = Propagation.REQUIRES_NEW)
@TransactionalEventListener
```

Qué aporta cada una:

| Anotación | Efecto |
|---|---|
| `@TransactionalEventListener` | Retrasa la ejecución hasta que la transacción del publicador hace **commit**. Si el publicador hace rollback, el listener no se ejecuta. |
| `@Async` | Una vez hecho el commit, ejecuta el listener en **otro hilo** (executor de Spring Boot), sin bloquear el hilo HTTP. |
| `@Transactional(REQUIRES_NEW)` | El listener abre una **transacción propia**, independiente de la del publicador. |

Secuencia real de un `GET /{hash}`:

```text
Hilo HTTP
  └─ LinkService.redirect()  @Transactional
       ├─ SELECT short_url
       ├─ publish(ClickLoggedEvent)
       │    └─ Modulith apunta la publicación en event_publication
       ├─ publish(LinkVisitedAnalyticsEvent)
       │    └─ Modulith apunta la publicación en event_publication
       └─ COMMIT  ──────────────────────────────┐
                                                │  (aquí ya se puede responder 307)
Hilo del executor                               ▼
  └─ LinkStatsListener.onClick()   REQUIRES_NEW
  └─ LinkStatsListener.onVisited() REQUIRES_NEW
       └─ COMMIT propio
```

Consecuencias que hay que saber explicar:

- El `307` se responde **antes** de que analytics escriba: consistencia eventual.
- Un fallo del listener **no revierte** el clic ni el enlace; solo su propia transacción.
- El orden entre eventos no está garantizado; por eso las operaciones son idempotentes y
  `lastClick` solo avanza.
- Si no hubiera transacción en el publicador, `@TransactionalEventListener` no se ejecutaría
  (`fallbackExecution = false` por defecto). En este proyecto todos los publicadores son
  `@Transactional`.

### 6.2 `event_publication`: el registro de eventos de Modulith

No es una tabla de analytics. Es una tabla **del framework**, en la misma base de datos.
Guarda una fila por cada pareja **(evento, listener)** que hay que entregar.

La escribe Modulith, no tu código, **en la misma transacción que el publicador**. Eso es lo
que da la garantía: si el negocio hace commit, la publicación queda registrada; si el
negocio hace rollback, la publicación desaparece con él.

Esquema v1 (el que usa el proyecto con Modulith 2.0.7):

| Columna | Tipo | Para qué |
|---|---|---|
| `id` | UUID PK | Identificador de la publicación |
| `listener_id` | TEXT | Listener destino |
| `event_type` | TEXT | Clase del evento |
| `serialized_event` | TEXT | Evento serializado a JSON |
| `publication_date` | timestamptz | Cuándo se publicó |
| `completion_date` | timestamptz | Cuándo terminó bien; `NULL` = pendiente |

Índices: uno por hash de `serialized_event` y otro por `completion_date`.

El esquema v2 opcional añade `status` (`PUBLISHED`, `PROCESSING`, `COMPLETED`, `FAILED`,
`RESUBMITTED`, `ABANDONED`), `completion_attempts` y `last_resubmission_date`.

Ciclo de vida:

1. El publicador inserta la fila con `completion_date = NULL`.
2. Si el listener termina bien, se marca `completion_date`.
3. Si el listener falla o el proceso muere, la fila queda incompleta.
4. Al arrancar, Modulith puede **republicar las incompletas** (republish outstanding).
5. Modo de finalización por defecto: `UPDATE`. Las filas completadas **no se borran solas**;
   hay que purgarlas con `CompletedEventPublications` o cambiar a `DELETE`/`ARCHIVE`.

Consecuencia en este proyecto: no hay purga configurada, así que `event_publication` crece.
Volumen aproximado por redirect: **4 filas** (ClickLogged → clicks, ClickLogged → analytics,
LinkVisited → analytics, LiveClick → streaming) más 1 por creación de enlace. Es una mejora
pendiente que puedes mencionar como límite conocido.

### 6.3 at-least-once: “al menos una vez”

Significa que cada evento se entrega **una o más veces**. No es “exactamente una vez”.

Por qué no hay exactly-once: procesar el evento y marcar la publicación como completada son
dos escrituras distintas. Si el proceso cae entre ambas, al reiniciar la publicación sigue
incompleta y se reentrega, aunque el efecto ya se hubiera producido.

```text
listener OK → COMMIT del efecto
                  │
                  X  cae el proceso antes de marcar completion_date
                  │
reinicio → publicación incompleta → se vuelve a entregar
```

Implicaciones:

- Los consumidores **deben ser idempotentes**: mismo evento dos veces = mismo estado.
- El orden de entrega no está garantizado.
- Los efectos externos (correo, cobro, webhook) necesitan su propia clave de deduplicación.
- Exactly-once real requeriría coordinación distribuida; en la práctica se simula con
  idempotencia.

Cómo lo resuelve este proyecto:

| Consumidor | Deduplicación |
|---|---|
| `analytics.onClick` | `processed_click_event` por `eventId` |
| `analytics.onVisited` | `processed_click_event` por `eventId` |
| `analytics.onCreated` | `insertIfAbsent(hash)`, la PK es el hash |
| `clicks.RecordClick` | `processed_click_event` por `eventId` (comparte la tabla) |
| `streaming.LiveClick` | reutiliza el `eventId` del clic |
| Upserts de contadores | `ON CONFLICT` atómico: repetir no duplica |

Con dos réplicas, un reintento al arrancar puede hacer que el listener se ejecute en más de
una instancia. La deduplicación por `eventId` lo absorbe; sin ella, habría doble conteo.

---

## 7. Consulta `GET /api/stats/{hash}`

```
AnalyticsController.stats(hash)
  │ getLinkStats (puerto primario)
  ▼
LinkStatsService.findByHash(hash)           @Transactional(readOnly = true)
  │ store (puerto secundario)
  ▼
JpaLinkStatsStore.findByHash(hash, 60 s)
  ├─ findById(hash)                                    → si no hay, null → 404
  ├─ countByHash(hash)                                 → uniqueVisitors
  └─ countByHashAndOccurredAtGreaterThanEqual(hash, now−60s) → recentClickRate
```

- `recentClickRate` = **número de clicks en los últimos 60 s** (no clicks/segundo).
- La ventana es deslizante: se mueve con el reloj, no se reinicia cada minuto.
- Si no hay fila → `StatsNotFoundException` → `404 ProblemDetail` RFC 9457.

---

## 8. Tablas de analytics

| Tabla | Clave | Para qué | ¿Se poda? |
|---|---|---|---|
| `link_stats` | `hash` | `totalClicks`, `lastClick` | No |
| `link_unique_visitor` | `visitorKey = "hash:token"` | deduplicar visitantes por enlace | No (histórico) |
| `link_click_window` | `eventId` | clicks de los últimos 60 s; índice `(hash, occurredAt)` | Sí |
| `processed_click_event` | `eventId` | idempotencia | Sí, 7 días |

`ProcessedClickEventPruner` corre a las 3:00 (`0 0 3 * * *`) y borra IDs procesados
y filas antiguas de la ventana. **No** borra totales ni visitantes únicos.

---

## 9. Concurrencia e idempotencia

- Los incrementos son **upserts atómicos** en una sola sentencia:
  `insert ... on conflict (hash) do update set totalClicks = totalClicks + 1`.
  No hay leer-sumar-escribir, que perdería incrementos con dos réplicas.
- `lastClick` usa `CASE` para quedarse con el máximo: un evento viejo no lo retrocede.
- Visitantes: `on conflict (visitorKey) do update set hash = hash` (no-op).
- Evento duplicado: la PK de `processed_click_event` lo rechaza; rollback y reintento.
- Tests: 16 hilos en `LinkStatsConcurrencyTests`, 12 hilos en `UrlAnalyticsTests`,
  variantes contra PostgreSQL real con Testcontainers.

---

## 10. Privacidad y límites (para la defensa)

- No se guarda IP, solo SHA-256. Es pseudonimización, no anonimato criptográfico.
- Sin salt, el mismo visitante comparte token entre enlaces.
- `X-Forwarded-For`: el primer valor puede falsificarse si el cliente lo envía;
  con proxy de confianza habría que usar `X-Real-IP` o validar el proxy.
- `uniqueVisitors` es histórico y no se poda: crece con cada par enlace+visitante.
- Consistencia eventual: el `307` se envía antes de que analytics escriba.
- Sin autenticación en `/api/stats/{hash}`.
- No hay broker: nivel 3, no 4.

---

## 11. 0009: qué hace y por qué la nota es 10

- Antes de guardar un enlace, comprueba que la URL destino responde:
  - `HEAD`; si 405/501/403, fallback a `GET`.
  - Acepta `2xx` y `3xx`; rechaza `4xx`/`5xx`/timeouts/DNS.
  - Timeouts: conexión 2 s, petición 3 s.
  - Errores → `400` con `ProblemDetail` (`Invalid URL` o `URL Not Reachable`).
- Es **asíncrono**: `LinkController.create` devuelve un `DeferredResult`; el hilo HTTP queda
  libre y la validación corre en `urlValidationExecutor` (core 4, max 8, cola 50).
- El cliente **sigue esperando** el `201`/`400`; lo que no se bloquea es el hilo del servidor.
- La validación va **fuera de la transacción**: `TransactionTemplate` envuelve solo el
  `INSERT short_url` + `ShortUrlCreatedEvent`.
- Timeout del `DeferredResult`: 15 s → `504`. Executor saturado → `503`.
- Peso 8 espera nivel 2 → scalability 3.5. Nota: 5 + 3.5 + 1.5 = **10**.
- Evidencia: `AsyncCreateShortUrlTests` bloquea el validador y comprueba que MockMvc ya está
  en modo async antes de liberarlo.

### Allowlist de test

- Antes había un bypass hardcodeado de `example.com`/`localhost` que también se aplicaba en producción.
- Ahora es la propiedad `urlshortener.links.validation.trusted-hosts`, **vacía por defecto**:
  producción valida todos los hosts.
- Solo `src/test/resources/application-test.yaml` la rellena con dominios reservados,
  y `build.gradle.kts` activa el perfil `test` en las pruebas.
- Tests de regresión: el validador por defecto **sí** llama al cliente para `example.com`;
  con la allowlist configurada, no hace ninguna llamada.

---

## 12. `@Transactional`

- Agrupa operaciones: todo o nada. Spring abre, hace commit o rollback.
- Rollback por defecto ante excepciones no comprobadas (`RuntimeException`).
- `REQUIRED` (por defecto): se une a la transacción existente.
- `REQUIRES_NEW`: abre una transacción propia e independiente.
  Es la que aporta `@ApplicationModuleListener` para aislar analytics del publicador.
- `readOnly = true`: pista para lecturas, no control de acceso.
- **Self-invocation**: llamar a un método `@Transactional` desde la misma clase no pasa
  por el proxy de Spring y la anotación se ignora. Por eso el listener (otro bean)
  llama al service a través de la interfaz.

### 12.1 Ejemplo real: quién abre cada transacción en un clic

Petición: `GET /abc` (un clic).

```text
Hilo HTTP
  LinkController.redirect()                  ← NO transactional
    └─ LinkService.redirect()  @Transactional
         TX-A
         ├─ SELECT short_url
         ├─ INSERT event_publication  (ClickLogged → clicks)
         ├─ INSERT event_publication  (ClickLogged → analytics)
         ├─ INSERT event_publication  (LinkVisited → analytics)
         └─ COMMIT TX-A  ──────────────────► 307 al cliente
                                                │
                    ┌───────────────────────────┘
                    ▼  (después del commit, en otros hilos)
  clicks: listener            TX-B  (REQUIRES_NEW)
    └─ INSERT click + INSERT event_publication (LiveClickEvent) → COMMIT

  analytics: onClick          TX-C  (REQUIRES_NEW)
    └─ INSERT processed + UPDATE link_stats → COMMIT

  analytics: onVisited        TX-D  (REQUIRES_NEW)
    └─ INSERT processed + lastClick + visitor + window → COMMIT

  streaming: LiveClickListener      ← sin escritura en BD
    └─ broadcast SSE
```

Lectura de stats: `GET /api/stats/abc` abre una TX de solo lectura y hace tres `SELECT`.

Claves:

- **TX-A** es la única transacción “de negocio” del redirect; incluye las **tres**
  publicaciones del registro: dos listeners de `ClickLoggedEvent` (clicks y analytics)
  y uno de `LinkVisitedAnalyticsEvent`. `LiveClickEvent` añadirá la cuarta en TX-B.
- **TX-B, TX-C y TX-D** son independientes entre sí y de TX-A. Si una falla, las otras y el
  redirect siguen bien; la publicación incompleta se reintenta.
- Dentro de cada listener, sus escrituras son **todo o nada**: por ejemplo, `onVisited` no
  puede dejar el visitante contado pero la ventana sin insertar.
- El controller no abre transacción; el adaptador tampoco. La abre el servicio.
- En creación (`POST /api/link`) pasa igual: TX-A inserta `short_url` + publicación;
  después, otra TX crea la fila de `link_stats` con 0.

Matiz de la lectura: `readOnly = true` es una pista, no un aislamiento especial. En
PostgreSQL con `READ COMMITTED`, cada `SELECT` ve su propio snapshot; los tres counts
pueden no ser una foto perfectamente simultánea. No afecta a la corrección de los totales,
pero es honesto saberlo.

---

## 13. Estado de Git / CI / PRs

| Rama | Estado |
|---|---|
| `main` | `534fcf9`, con 0008 mergeada (PR #5); limpia y sincronizada |
| `chore/ci-quality-gate` | `.github/workflows/ci.yml`, commit `36631b7`, subida; PR pendiente |
| `fix/0009-honest-scaling` | card 0009 + allowlist test-only, commit `917b4ce`, subida; PR pendiente |
| `origin/urlExpiration` | 3 commits sin mergear (feature 0006 de Niklas) |

- **No hay CI en main todavía**. El workflow solo existe en su rama.
- Los PRs pendientes:
  - https://github.com/852698ClaudiaP/urlshortener-groupI/pull/new/chore/ci-quality-gate
  - https://github.com/852698ClaudiaP/urlshortener-groupI/pull/new/fix/0009-honest-scaling
- Mergear primero el CI; luego actualizar la rama de 0009 con `main` para que corra el check.

### Verificaciones hechas

- `./gradlew check` verde: **57 tests**, 0 fallos, 16 suites.
- `UrlAccessibilityValidationTests`: 14 tests.
- Producto en vivo: `POST /api/link` 201, `GET /{hash}` 307, `GET /api/stats/{hash}` 200.
- k6: 1312 checks, 0 fallos, p95 28 ms.
- Compose sano: `app1`, `app2`, `db`, `lb`.

---

## 14. Pendientes personales

- [ ] Mergear PR del CI (coordinando con Claudia).
- [ ] Mergear PR de 0009.
- [ ] Rebuild del compose y demo con URL real + URL muerta (ej. `https://www.unizar.es` y `/no-existe`).
- [ ] Oral de 0008 y 0009 + una feature ajena (CSV o streaming) para aspirar a “Strong”.
- [ ] Peer evaluation sumativa en Moodle.
- [ ] Revisar labs (cada uno tarde resta).
- [ ] Incluir `TEAM.md` en el zip final (no se commitea).
- [ ] Avisar del cruce de nombres de Niklas en `TEAM.md` (0005/0006 invertidos).

---

## 15. Glosario rápido

| Término | Significado |
|---|---|
| Módulo | Paquete con una responsabilidad (`links`, `analytics`) |
| Evento | Aviso de algo que ya ocurrió |
| Listener | Código que se despierta al llegar un evento |
| Read model | Tablas preparadas para leer rápido |
| Upsert | Insertar o actualizar si ya existe, en una sentencia |
| Idempotencia | Procesar dos veces el mismo evento = procesarlo una |
| Puerto | Interfaz/contrato |
| Adaptador | Implementación concreta del contrato |
| At-least-once | La entrega puede repetirse; hay que ser idempotente |
| Exactly-once | Una sola entrega; en la práctica se simula con idempotencia |
| `event_publication` | Tabla de Modulith que registra eventos pendientes/completados para reintentos |
| `@ApplicationModuleListener` | `@Async` + `@Transactional(REQUIRES_NEW)` + `@TransactionalEventListener`: otro hilo, transacción propia, tras el commit |
| Consistencia eventual | La lectura puede ir un poco por detrás de la escritura |

---

## 16. Preguntas típicas de defensa y respuesta corta

**¿Por qué analytics no consulta la tabla de clicks?**
Porque sería un `COUNT` creciente sobre datos de negocio y acoplaría módulos.
Se mantiene un read model propio con agregados.

**¿Qué pasa si analytics está caído?**
`links` sigue redirigiendo. Los eventos quedan pendientes en el registro de Modulith
y se reintentan; las stats se ponen al día después.

**¿Qué ocurre exactamente entre el commit y el listener?**
Al publicar, Modulith inserta la publicación en `event_publication` dentro de la misma
transacción. `@TransactionalEventListener` espera al commit; entonces `@Async` ejecuta el
listener en otro hilo y `REQUIRES_NEW` le abre una transacción propia. El `307` ya se ha
respondido, así que las stats son eventualmente consistentes.

**¿Qué es `event_publication`?**
La tabla del registro de eventos de Modulith: una fila por evento y listener, con
`completion_date` a `NULL` mientras está pendiente. Si el listener falla o el proceso muere,
la fila queda incompleta y se republica. No es una tabla de analytics y no la escribe tu código.

**¿Por qué at-least-once y no exactly-once?**
Porque el efecto y la marca de completado son dos commits distintos. Si el proceso cae entre
ambos, el evento se reentrega. Por eso los consumidores deduplican por `eventId`; exactly-once
real exigiría coordinación distribuida.

**¿Qué pasa si el listener falla?**
Su transacción (`REQUIRES_NEW`) hace rollback, pero el clic y el enlace ya están confirmados.
La publicación queda incompleta y se reintenta. El error no llega al cliente HTTP.

**¿Por qué el mismo evento no se cuenta dos veces?**
Por `processed_click_event`: si el `eventId` ya está, se ignora. La PK protege la carrera.

**¿Cómo funcionan dos réplicas?**
Todo el estado está en PostgreSQL. Los upserts son atómicos; no hay contadores en memoria.

**¿Por qué 0008 es nivel 3 y no 4?**
Porque el evento nuevo se consume dentro del proceso con Modulith, sin broker externo.

**¿Por qué 0009 es nivel 2?**
Porque el controller devuelve un `DeferredResult` y la validación corre en un executor acotado:
el hilo HTTP queda libre mientras se comprueba la URL. El cliente sigue esperando el 201/400.

**¿Qué pasa si el executor se satura?**
Se rechaza la tarea y se devuelve `503`; no se crean hilos sin límite.

**¿Qué pasa si la validación tarda más de 15 s?**
El `DeferredResult` expira y se devuelve `504`; no se inserta el enlace.

**¿Por qué SHA-256 de la IP?**
Para contar visitantes únicos sin almacenar la IP. Es pseudonimización; hay que
reconocer que no es anonimato y que `X-Forwarded-For` es falsificable sin proxy de confianza.

**¿Qué es `recentClickRate`?**
El número de clicks en los últimos 60 s. No es una tasa por segundo.

---

## 17. Comandos útiles

```powershell
# Gates completos
.\gradlew check --console=plain

# Producto
docker compose up --build -d
docker compose ps
docker compose --profile load run --rm k6

# API
curl.exe -i -X POST -d "url=https://www.unizar.es" http://localhost:8080/api/link
curl.exe -i http://localhost:8080/{hash}
curl.exe -i http://localhost:8080/api/stats/{hash}

# Git
git status -sb
git log --oneline -5
```
