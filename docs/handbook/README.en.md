# IceeBoot project handbook

[简体中文](README.md) · **English**

IceeBoot combines a Vue 3 administration console with a Java 21 backend. Applicants use it to submit and track approvals. Administrators manage access, configure model and sandbox providers, publish agents and investigate runs. This page gives the first-run sequence in English. The linked task chapters in this site are in Chinese; both source repositories also provide English guides.

![Console dashboard in a local mock session](static/img/console/dashboard.png)

## Try it locally

From the frontend repository, use Node matching `^20.19.0 || >=22.12.0`, run `npm ci`, then `npm run dev:mock`. Open the local Vite URL, normally http://localhost:4396, and sign in with the demo account `admin` and demo password `111111`. Changes in the mock session can reset on reload.

For live mode, create an isolated MySQL development database, import the baseline there, configure Redis and the backend process environment, and run `mvn spring-boot:run`. The baseline SQL contains destructive table statements. Existing installations use versioned migrations. In the frontend set `VITE_USE_MOCK=false` and `VITE_APP_BASE_API=http://localhost:9000/iceeboot`, then run `npm run dev`. Verify that the database account you signed in with can see its assigned menus. [Backend setup and environment variables](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/README.en.md#database-setup) · [Frontend setup](https://github.com/perfectNB/IceeBoot-frontend-vue/blob/master/README.en.md#live-start)

## Complete a task end to end

| Task | What to do | Evidence of success |
| --- | --- | --- |
| Add a protected business page | Register the page component, menu, method/path permission and role grants. [AI-assisted worked example](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/README.en.md#ai-menu) | A read-only role can list records and is denied write access. |
| Publish an agent | Create and test a model connection, attach skills and tools, save a draft, preflight it and publish. [Agent guide](doc/ai/overview.md) | A fresh session uses the release and returns a run ID. |
| Run a script | Configure the provider's server-side credentials, register its template and bind it to the agent. [Sandbox guide](doc/ai/sandbox.md) | A sample file can be uploaded, processed and downloaded. |
| Use memory or schedules | Choose the scope and sharing grants for profile fields; set a time zone and frequency for recurring work. [Memory](doc/ai/memory.md) · [Schedules](doc/ai/operations.md) | A new session retrieves allowed fields and a trigger links to its run. |
| Process an approval | Publish an expense form with a reviewer role, submit as an eligible applicant and handle the task in the reviewer's inbox. [Approvals](doc/workflow/approvals.md) | The applicant can see the decision in the approval history. |
| Connect a business service | Configure the provider and use a dedicated test recipient, file or merchant order. [Storage](doc/file/oss.md) · [Email](doc/notification/email.md) · [SMS](doc/notification/sms.md) · [Payments](doc/pay/channels.md) | Verify delivery, file contents or the callback and entitlement status against provider records. |

![Provider selection in the sandbox template editor](static/img/console/provider-form.png)

## Extend and operate the framework

Use the frontend code generator for Vue forms and lists. The browser's Java generator previews generic templates; the backend's `CodeGenerator` writes files into the project's actual packages. Keep DTOs, VOs, migrations, menu grants and API tests together. Run each affected repository's `sh scripts/verify.sh` before releasing. [Code layout](doc/guide/structure.md) · [Java generator](doc/generator/backend-generator.md) · [Vue generator](doc/generator/frontend-generator.md) · [Operations](doc/guide/operations.md) · [Troubleshooting](doc/help/faq.md)

## Verify memory across two sessions

Publish a text agent with a private text field called `city`. Tell the agent where you live, check the server write receipt, then start a second session with the same account and agent. Ask for your city and check the recall receipt and session version. An authorized administrator can search the agent's user directory and inspect the selected user's fields, relations and aliases. [Illustrated memory walkthrough (Chinese)](doc/ai/memory.md) · [Performance and run records (Chinese)](doc/ai/operations.md)

![Demonstration chat showing a write and a recall](static/img/console/conversation-receipts.png)
