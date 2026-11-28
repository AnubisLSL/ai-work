# AI Support Ticket Assignment

Java 17 + Spring Boot 3 full-stack sample using a layered backend, MyBatis Mapper XML, MySQL, Flyway, and a static browser UI.

## Layers

- `controller`: REST endpoints and global HTTP exception handling
- `controller.dto`: request/response contracts
- `service`: business use cases and transaction boundaries
- `mapper`: MyBatis mapper interfaces
- `entity`: database entities
- `src/main/resources/mapper`: explicit SQL statements and result mapping
- `infrastructure/ai`: Qwen adapter and intent parsing
- `src/main/resources/static`: browser UI, CSS, and API calls

SQL is written in `TicketMapper.xml`. No JPA/Hibernate or generated CRUD is used.

## Run

1. Open the project in IntelliJ IDEA, reload Maven, and set Project SDK/Maven JRE to JDK 17+.
2. Confirm local MySQL 8 is running. This project uses schema `backend_ai_assignment`; Flyway applies the support-ticket migration at startup.
3. `config/application-local.yml` contains machine-local MySQL and Qwen settings. Spring Boot loads it from the project config directory at runtime. It is ignored by Git and Docker and is not packaged into the application JAR. Replace values through environment variables on other machines.
4. Run `BackendAiAssignmentApplication`.
5. Open `http://localhost:8123` for the frontend. It calls the backend's `/api` endpoints on the same origin.

Environment overrides: `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `DASHSCOPE_API_KEY`, `DASHSCOPE_BASE_URL`, `DASHSCOPE_MODEL`.

## Docker Compose

The Docker setup starts the Spring Boot service and an isolated MySQL 8.4 container; Flyway creates the ticket table on first start.

1. Copy `.env.docker.example` to `.env` and set `DB_PASSWORD` and `DASHSCOPE_API_KEY`.
2. From the project directory run `docker compose up --build -d`.
3. Open `http://localhost:8123`.
4. Stop with `docker compose down`; add `-v` only if you also intend to delete the persisted container database volume.

The Compose database is separate from the MySQL instance installed on the Windows host. To connect to the host database instead, set `DB_URL` to a reachable host URL (often `jdbc:mysql://host.docker.internal:3306/backend_ai_assignment?...`) and ensure MySQL accepts Docker-host connections. Do not expose the host DB to networks you do not trust.
## Frontend features

- Natural-language assistant calls `POST /api/assistant/stream` and receives `start`, `token`, `result`, `done`, or `error` events over SSE. The non-streaming JSON endpoint remains available at `/api/assistant/commands`.
- The SSE flow uses native Qwen Function Calling (`tools` / `tool_calls`), executes the allowed mapper method, then streams Qwen's final answer.
- Qwen selects an allowlisted tool (`create_ticket`, `query_tickets`, or `close_ticket`); the service validates arguments, executes Mapper XML SQL, and sends the tool result back to Qwen for a final answer.
- Ticket form calls `POST /api/tickets`.
- List/filter calls `GET /api/tickets`.
- Close action calls `POST /api/tickets/{id}/close`.

## Logs and tracing

`RequestTraceFilter` creates or accepts a safe `X-Request-Id`, returns it in the response, and stores it in SLF4J MDC as `traceId`. HTTP method/path/status/duration, assistant action, Qwen model/attempt/latency/result, ticket IDs, and failures are logged. Full prompts, ticket descriptions, and API keys are not logged.

Logs print to the console and roll to `logs/application.log`; daily archives are compressed, rotated at 20 MB, and retained for 30 days (2 GB cap). When the UI shows a Trace ID, search that value in the IDEA Run console or the log files to follow the request through the controller, service, and AI adapter.

## API

Assistant example:

```http
POST /api/assistant/commands
Content-Type: application/json

{"message":"紧急：用户无法登录学习平台，请创建工单"}
```

Other endpoints: `GET /api/tickets`, `POST /api/tickets`, `POST /api/tickets/{id}/close`, `GET /actuator/health`.

### REST API reference

All endpoints are served from the same origin as the UI, so browser CORS configuration is not needed.

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/api/tickets` | List tickets |
| `POST` | `/api/tickets` | Create a ticket directly |
| `POST` | `/api/tickets/{id}/close` | Close a ticket |
| `POST` | `/api/assistant/commands` | Non-streaming Qwen Function Calling |
| `POST` | `/api/assistant/stream` | SSE Function Calling and streamed answer |
| `GET` | `/actuator/health` | Health status |

Direct creation body:

```json
{"title":"登录失败","description":"用户无法进入学习平台","priority":"HIGH"}
```

Assistant body:

```json
{"message":"请创建一个高优先级工单，学习平台登录失败"}
```

Ticket APIs return JSON. The SSE endpoint returns `text/event-stream` events named `start`, `token`, `result`, `done`, or `error`; send an `Accept: text/event-stream` header. Each response includes `X-Request-Id` for log correlation.