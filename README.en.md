# IceeBoot backend developer guide

[简体中文](README.md) · **English**

[Illustrated project handbook](docs/handbook/README.en.md) · [Backend developer guides (Chinese)](docs/README.md)

IceeBoot serves the admin console with Java 21, Spring Boot 3.5.5 and MyBatis-Plus. MySQL stores accounts, permissions, approval versions and run history. Redis supports sign-in and caching. AgentScope Java assembles models, tools and sandboxes, while Quartz handles scheduled work.

| Goal | Start here |
| --- | --- |
| Sign in to a fresh installation | [Create the database](#database-setup) → [Configure Redis and start the service](#first-login) |
| Add a protected page and API | [AI-assisted menu setup](#ai-menu) → [Code layout and verification](#development) |
| Run a script-enabled agent | [Connect a sandbox](#e2b-setup) → [Publish and invoke](#agent-release) → [Track runs](#operations) |
| Build approvals, payments or notifications | [Business modules](#modules) |

Console screenshots use the frontend's local demo data. The database example uses an isolated development database. You can explore the UI before configuring external services. [Project handbook, Chinese](https://gitee.com/woshinibaba438cnmlgb/iceeboot-document/blob/main/README.md) · [Frontend guide](https://github.com/perfectNB/IceeBoot-frontend-vue/blob/master/README.en.md)

<a id="database-setup"></a>

## Create a dedicated development database

You need JDK 21, Maven, MySQL 8, and Redis 6.2 or later. These examples assume the backend and database run on your machine. Connect to MySQL with an account that can create databases and users. Choose a local password for the application account and run the following SQL.

```sql
CREATE DATABASE iceeboot_dev CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'iceeboot_app'@'localhost' IDENTIFIED BY 'replace-with-your-local-database-password';
GRANT ALL PRIVILEGES ON iceeboot_dev.* TO 'iceeboot_app'@'localhost';
```

From the root of the backend repository, connect with the new account. If `SHOW TABLES` returns no rows, import the snapshot of tables, menus, roles, and accounts. **Run `iceeboot.sql` only against a new, dedicated development database. It contains `DROP TABLE` statements and historical business data.** Use versioned migrations for existing deployments. For production, prepare a reviewed baseline with historical records removed.

```bash
mysql -h 127.0.0.1 -u iceeboot_app -p iceeboot_dev -e 'SHOW TABLES'
mysql -h 127.0.0.1 -u iceeboot_app -p iceeboot_dev < iceeboot.sql
mysql -h 127.0.0.1 -u iceeboot_app -p iceeboot_dev -e \
  'SELECT DATABASE(), COUNT(*) AS tables_after_import FROM information_schema.tables WHERE table_schema=DATABASE()'
```

Importing this snapshot on MySQL 8.0.46 produced **49 tables before the first application startup**. Startup migrations create additional tables.

![MySQL reports the active database and its 49 tables after importing the snapshot](docs/screenshots/database-setup-en.png)

Test Redis from the environment that will run the Java process. For a local instance without a password, `redis-cli -h 127.0.0.1 -p 6379 PING` should return `PONG`. For an instance with a password or ACL, use `redis-cli --user <username> --askpass PING`. Inside a container, `127.0.0.1` refers to that container. For Docker Compose, use the Redis service name and container port.

<a id="first-login"></a>

## Start the service and verify sign-in

`APP_PROFILE` selects the Spring profile. The default is `test`. See [application.yml](src/main/resources/application.yml) and the [test](src/main/resources/application-test.yml), [dev](src/main/resources/application-dev.yml), and [prod](src/main/resources/application-prod.yml) settings.

Set the following variables in the shell where you will start the application, or under **Environment variables** in your IntelliJ IDEA run configuration. Replace the password and key placeholders with your own values.

```bash
export APP_PROFILE=test
export DB_URL='jdbc:mysql://127.0.0.1:3306/iceeboot_dev?allowPublicKeyRetrieval=true&useSSL=false&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai'
export DB_USERNAME='iceeboot_app'
export DB_PASSWORD='<password-you-set-for-iceeboot_app>'
export REDIS_HOST='127.0.0.1'
export REDIS_PORT='6379'
export REDIS_USERNAME='default'
export REDIS_PASSWORD=''
export REDIS_DATABASE='0'
export JWT_SECRET_KEY='<independently-generated-signing-key>'
export AI_CONFIG_ENCRYPTION_KEY_ID='local-v1'
export AI_CONFIG_ENCRYPTION_KEY='<32-random-bytes-encoded-as-base64>'
export YUN_GOU_OS_MCH_ID='local-demo'
export YUN_GOU_OS_KEY='local-demo'
```

- Run `openssl rand -base64 32` twice to generate separate signing and encryption keys. Store each value and reuse it across restarts. The backend encrypts model API keys, tool request headers, and agent sandbox environment variables. You need the decryption key to read previously saved configuration. See the [key rotation guide](docs/agent-maintenance-20261111.md).
- Set `REDIS_USERNAME` and `REDIS_PASSWORD` to match your Redis instance. The example uses the default account on a local instance without a password. The JDBC options that disable TLS are for local development.
- The `test` and `prod` profiles inject `YUN_GOU_OS_MCH_ID` and `YUN_GOU_OS_KEY` into the login and payment services at startup. The example values support local startup and password login. Supply the merchant credentials from your deployment environment when integrating the corresponding WeChat or payment channels.

![Spring datasource and Redis settings mapped to their environment variables in the test profile](docs/screenshots/backend-connections-en.png)

```bash
java -version
mvn -version
mvn spring-boot:run
```

On first startup, the backend applies registered migrations, creates missing entity tables, and populates role-based access control records. Run the following query against your development database to see which migrations completed. The service verifies checksums for applied scripts, so give each subsequent migration a new version.

```sql
SELECT version, description, installed_at
FROM t_agent_schema_history ORDER BY version DESC LIMIT 5;
```

**Sign in.** In the frontend repository, run `npm ci` followed by `npm run dev`. Open the [local homepage](http://localhost:4396) and sign in with an active administrator account from your development database. Set `VITE_APP_BASE_API=http://localhost:9000/iceeboot` in the frontend. The full API root is `http://localhost:9000/iceeboot/api`. For password login, the backend checks login limits in Redis, verifies the account in MySQL, and issues an access token.

<details>
<summary>Setting the administrator password for a fresh local development database</summary>

The snapshot includes an `admin` account. The deployment owner controls its password. The standalone frontend demo has its own credentials. For a newly created personal development database, set an initial password before opening the service. The backend uses BCrypt. If you have Apache's `htpasswd` utility, run `htpasswd -nBC 12 admin` and enter your chosen password when prompted. Copy the entire hash after `admin:` in the output.

Confirm the account and replace the placeholder with that hash in the fresh database.

```sql
USE iceeboot_dev;
SELECT id, username, status FROM t_user WHERE username='admin' AND del_flag=0;
UPDATE t_user SET password='<full-BCrypt-hash>'
WHERE username='admin' AND del_flag=0 AND status='active';
```

Confirm one row was updated. Sign in with `admin` and the password you entered. In an existing shared deployment, ask the administrator to provision an account. Management endpoints for agent features such as sandboxes and model connections also require the `superAdmin` role.

</details>

<a id="ai-menu"></a>

## Add a role-protected business page with an AI assistant

The following example adds an **Inspection Records** page under **System Management**. Open both repositories in the same coding workspace and give the assistant this prompt. A page, list endpoint, and versioned migration allow the same feature to be deployed to another environment.

```text
Read AGENTS.md in both repositories and inspect an existing System Management page.
Add System Management → Inspection Records. Use /admin/system/inspection-records for
the route path and InspectionRecords for both the route and Vue component name.

Implement the frontend page, its list request, and GET /v1/inspections on the backend,
with a paginated response. Use system:inspection:view for viewing the page and
system:inspection:list:api for the list endpoint.

Follow the existing backend package structure. Annotate the controller with
@RequirePermission(dynamic = true). Use a query object for pagination and return the
project's R response wrapper with a VO.

Add and register an idempotent versioned migration for the menu, permissions, and
role associations. Grant the feature to superAdmin by default. If a regular role
needs it, list the role codes and ask me which one to grant.

Build frontend routes from the menus returned by the API. Use the existing src/api
request wrapper. Update the permission catalog and relevant tests. List the changed
files, migration SQL, and acceptance checks for an administrator and an unauthorized
account. Verify using a development database only.
```

Use the three console screens below to review the result. The screenshots use the built-in User Management page and its list permission as a reference. To grant a role access to an existing page, you can make the assignments in the console.

1. **System Management → Menu Management.** In `t_menu`, check the parent, the unique route name `InspectionRecords`, the display title, path, component, enabled status, and view permission. The frontend searches `src/pages/**/*.vue` by component name. Set `component` to the matching page name without the `.vue` suffix.

   ![Menu form showing the parent, route name, path, component, and display settings](docs/screenshots/menu-editor.png)

2. **System Management → Permission Management.** Menu and button permissions control which actions appear in the frontend. Register the list API in `t_permission` with `type=api`, `method=GET`, `path=/v1/inspections`, and `code=system:inspection:list:api`. Omit the host, the application context `/iceeboot/api`, and query parameters from this path. Give write operations separate permissions so a role with list access can only read the records.

   ![API permission form showing the permission code, HTTP method, and backend path](docs/screenshots/permission-editor.png)

3. **System Management → Role Management.** Assign menus through `t_role_menu` and permissions through `t_role_permission`. A regular role needs the target menu, its parent navigation entry, and the permissions required by both the page and its API. In migrations, look up roles by code so the same script works with different numeric IDs.

   ![Role menu tree with the parent menu and page entries](docs/screenshots/role-menus.png)

   ![Role permission tree for page access and individual operations](docs/screenshots/role-permissions.png)

**Verify access.** Check that the new script appears in [db/agent](src/main/resources/db/agent) and in the list maintained by the [migration catalog](src/main/java/com/iceeboot/framework/service/database/MigrationCatalog.java). Add the protected endpoint to the [API permission catalog](src/test/resources/rbac/permission-catalog.json). Start the backend against the development database and check the migration history. Sign in again as an administrator, open the page through its menu, and load the list. Then call the endpoint directly with an unauthorized account and verify that the response denies access. This checks the server-side authorization as well as what the UI displays. See the [framework permission conventions](docs/framework-permissions-20261111.md).

<a id="e2b-setup"></a>

## Connect a sandbox and register a template

**Version check.** Provider selection requires a backend containing migration V036 and a frontend with the provider selector. Earlier releases use the Alibaba Cloud E2B connection.

Script tools execute commands in a remote workspace. Publish an image or template with the required dependencies on the provider first. Configure the matching connection in the backend process, restart it, and register the provider's template ID in **Sandbox templates**.

| Provider selection | API endpoint (include https://) | Sandbox domain (hostname only) | Credential |
| --- | --- | --- | --- |
| Alibaba Cloud E2B | `ALIYUN_E2B_API_BASE_URL` | `ALIYUN_E2B_DOMAIN` | `ALIYUN_E2B_API_KEY` |
| E2B-compatible service | `E2B_COMPATIBLE_API_BASE_URL` | `E2B_COMPATIBLE_DOMAIN` | `E2B_COMPATIBLE_API_KEY` |

Give the record a local code such as `report_python`, select the provider and enter its template ID. The lifetime accepts 60–3600 seconds and defaults to 600. Both connections can be used in one deployment. Migration V036 assigns Alibaba Cloud E2B to existing templates.

![Provider, template ID and timeout in the sandbox editor](docs/screenshots/sandbox-template.png)

To support another protocol, implement `AgentSandboxProvider` and use the provider code as its Spring bean name. Preflight and execution resolve the same registered provider. Native OpenSandbox support requires an additional adapter. [Provider interface and implementations](src/main/java/com/iceeboot/framework/service/agent) · [Example image](deploy/e2b)

<a id="agent-release"></a>

## From a model connection to the first run

1. In **Model connections**, enter the vendor, protocol, actual model ID and API key. Enable and test the connection. A live test sends a model request.
2. Create an agent with a unique code, instructions and a model. Attach the skills, HTTP or script tools, allowed MCP tools, knowledge retrieval connections or child agents the task needs. For scripts, enable the sandbox in basic settings and choose a template.
3. Save the draft and run the skills and environment preflight. A live sandbox preflight creates a temporary instance and may incur provider charges. Publish, open a new session, and confirm the release version in the run record.

![Model connection form](docs/screenshots/model-connection.png)

![Select a sandbox template in agent settings](docs/screenshots/agent-sandbox.png)

Use an authorized super-admin access token. Replace `assistant` with the published agent code. Read `result.output` for the answer and use `result.runId` to trace model calls, tools and child runs.

```bash
curl -sS -X POST 'http://localhost:9000/iceeboot/api/v1/agent-console/agents/by-code/assistant/invoke' \
  -H "Authorization: Bearer ${ACCESS_TOKEN}" -H 'Content-Type: application/json' \
  -d '{"input":"Summarize your responsibilities."}'
```

<a id="operations"></a>

## Sessions, memory and operations

| Feature | Behavior and evidence to inspect |
| --- | --- |
| Sessions, files and streaming | History is scoped to agent, user and session. Upload a test file, run a skill and download the result to validate delivery. [Workbench and attachments](docs/agent-workbench.md) · [Streaming events](docs/agent-streaming.md) |
| Long-term memory | Private profiles belong to a user-agent pair. Shared agent experience requires review. The separate general-profile screen manages common fields, with values stored per user and field-level sharing grants. [Memory policies](docs/agent-memory.md) |
| Schedules | Run once, daily, weekly or on a Quartz cron schedule. Each trigger opens a fresh session on the latest release. Inspect trigger history for skipped runs and follow a run ID for execution details. [Scheduling rules](docs/agent-schedules.md) |
| Quotas and cost | Daily request counts, per-run budgets and concurrency limits are distinct. The usage view shows tokens and estimates cost when connection-specific pricing is configured. [Limits, cancellation and key rotation](docs/agent-maintenance-20261111.md) |
| Skill import | Preview an archive or a public GitHub repository, check codes and resources, then confirm the import. [Import format and limits](docs/skill-import.md) |

![Agent schedule management](docs/screenshots/schedules.png)

<a id="modules"></a>

## Business modules

- **Approvals.** Design fields, branches, applicant roles and reviewers. Publish a template and submit it from the launch page. Applicants track rounds and history in their applications. Reviewers act on their own inbox. The service checks roles, release versions and revisions. [Workflow services](src/main/java/com/iceeboot/framework/service/workflow)
- **Payments.** YunGouOS, WeChat Native and Alipay support QR payments. Trace the merchant order number through callback verification and entitlement delivery. Enable the official channels in deployment configuration. [Channel setup](docs/payment-channels.md)
- **Files and notifications.** Configure OSS credentials and buckets before uploading. Select an active email or SMS channel and keep the provider's message ID to check delivery. [Storage](src/main/java/com/iceeboot/framework/controller/oss) · [Email](src/main/java/com/iceeboot/framework/controller/email) · [SMS](src/main/java/com/iceeboot/framework/controller/sms)
- **Monitoring.** System tasks schedule deployed Java jobs. Use the Redis view to inspect keys and TTLs and the log view to correlate requests with failures.

![A released expense template visible to the applicant](docs/screenshots/launch.png)

<a id="development"></a>

## Development and troubleshooting

| Task | Where to start |
| --- | --- |
| Extend APIs, persistence, or transactions | [Controllers](src/main/java/com/iceeboot/framework/controller), [services](src/main/java/com/iceeboot/framework/service), [data objects](src/main/java/com/iceeboot/framework/entity), and [mappers](src/main/java/com/iceeboot/framework/mapper). Use DTOs or query objects for inputs and VOs for outputs. See the [development conventions](AGENTS.md). |
| Work with models, skills, tools, MCP, knowledge bases, or sandboxes | [Agent services](src/main/java/com/iceeboot/framework/service/agent), [agent configuration](src/main/java/com/iceeboot/config/agent), and [skill import guide](docs/skill-import.md). |
| Extend workflows and approvals | [Workflow services](src/main/java/com/iceeboot/framework/service/workflow) handle designs, releases, eligible applicant roles, amount-based routing, countersignatures, and approval history. |
| Integrate payments or generate code | [Payment channels](docs/payment-channels.md) and [code generator](src/main/java/com/iceeboot/generator). |
| Run tests or build the JAR | From the repository root, run `sh scripts/verify.sh` for convention checks and Maven `clean verify`. Run the artifact in the same environment with `java -jar target/iceeboot-backend-java-1.0.0.jar`. |

![Workflow designer showing eligible roles, workflow steps, and approval configuration](docs/screenshots/workflow.png)

| Symptom | What to check |
| --- | --- |
| Database connection or migration error at startup | Connect to the target database as the application user from the backend environment. Check the profile, database name, grants, migration version, and logs. Back up the database and encryption keys before upgrading an existing deployment. |
| The page loads, but sign-in reports a Redis connection failure | Test `PING` using the backend's Redis host, port, username, and password. Check any container port mappings and where the backend runs. |
| The menu appears but the page cannot open, or a list or button returns access denied | Check the component name, the menus assigned to the current role, the button permission, and the HTTP method and path of the API permission. Some endpoints also check resource ownership or require the `superAdmin` role. |
| The template was saved, but preflight fails | Check that the backend process has all three E2B variables, the template is ready in the same region, and the runtime dependencies are installed. Look for the failing item in the preflight report. |
| You need to check endpoint parameters | Open [local Swagger UI](http://localhost:9000/iceeboot/api/swagger-ui/index.html) or the [OpenAPI JSON](http://localhost:9000/iceeboot/api/v3/api-docs). For an API definition error, use the response's `traceId` to find the matching log entry, then check the controller path and request DTO. |

[License](LICENSE)

### Verify a memory write and measure chat latency

Enable a text field such as `city` in a test agent's private profile, then save and publish. Start a new session and say “Please remember that I live in Hangzhou.” Check the receipt under the reply. If extraction is queued, wait for it to finish. Start another session with the same account and ask which city you live in. Receipts show whether memory was retrieved, written, submitted for review or processed in the background. The version beside the session title identifies the release used for that conversation.

The following screens use demonstration data. They show the retention rule that applies at the next write, the receipt for a particular turn and the administrator's view of the selected user's related entities. [Memory implementation guide (Chinese)](docs/agent-memory.md)

![Per-field retention in the agent policy](docs/screenshots/retention-policy.png)

![Write and recall receipts under the corresponding replies](docs/screenshots/conversation-receipts.png)

![An agent user's profile with a related person and an alias](docs/screenshots/user-entities.png)

For a local regression baseline, the following test uses H2 and a deterministic model. Each user gets a fresh session. Once the batch completes, the test drains the extraction queue and checks that each user's city is available for recall.

```bash
mvn -q -Dtest=AgentLatencyIT -Dbench.requests=20 -Dbench.concurrency=4 test
```

To measure the HTTP stream, set the test account's access token in the `ICEEBOOT_BENCH_TOKEN` environment variable. This command creates 12 sessions and uses the model and sandbox configured for the published test agent.

```bash
python3 scripts/bench-agent.py --base-url http://localhost:9000/iceeboot --agent-code demo --requests 12 --concurrency 4
```

The output includes success and failure counts, plus P50 and P95 for successful requests. First text measures time from request start to the root agent's first text delta. Cold starts count new sandbox instances. Missing samples yield null. On MySQL 8, set `@agent_code` to the agent's code and run the SQL report in the same connection to inspect the past 24 hours. Background memory latency runs from enqueue to the first automatically applied change, including queue time. It excludes manual review, failed jobs and jobs with no change. [Server latency report](docs/sql/agent-latency.sql)

[Backend developer documentation index (Chinese)](docs/README.md)
