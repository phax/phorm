# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

Phorm — standalone XML document validation service built on the [phive](https://github.com/phax/phive) validation engine and [phive-rules](https://github.com/phax/phive-rules). Supports 30+ international e-invoicing/document standards (Peppol, XRechnung, ZUGFeRD, FatturaPA, Facturae, ZATCA, etc.). Java WAR application using the Helger Photon web framework, deployed to Tomcat.

## Build & Run Commands

```bash
# Build (requires Java 21+)
mvn clean install

# Build via Docker Maven image (no local Java needed)
./build-with-docker.sh clean install

# Run tests
mvn test

# Run a single test class
mvn test -Dtest=AppVersionTest

# Run a single test method
mvn test -Dtest=AppValidatorTest#testBasic

# Build Docker image (also tags as phelger/valsvc for backwards compat)
# (always downloads the WAR of VERSION from the GitHub release, never uses target/*.war)
docker build --pull --build-arg VERSION=3.0.0 -t phelger/phorm .

# Run Docker container
docker run -d --name phorm -p 8080:8080 phelger/phorm
```

**Local dev server**: Run `com.helger.phorm.jetty.RunInJettyPhorm` as a main class (port 8090, stop port 9090). Stop with `JettyStopPhorm`.

## Architecture

### API Layer (`com.helger.phorm.api`)
- `AbstractAPIInvoker` / `CommonAPIInvoker` — base classes handling X-Token auth and request parsing
- `ApiPostValidate` — POST `/api/validate/{vesid}` — validate XML against a specific VESID
- `ApiGetAllVESIDs` — GET `/api/get/vesids` — list all registered validation executor set IDs
- `ApiGetVersion` — GET `/api/get/version` — major and minor version only (no micro version, no token); JSON by default, `major.minor` with `Accept: text/plain`
- `ApiPostDetermineDocDetails` — POST `/api/determinedoctype` — auto-detect document format
- `ApiPostDetermineDocTypeAndValidate` — POST `/api/dd_and_validate` — detect + validate in one call
- `ApiGetAdminRepositories` — GET `/api/admin/repositories` — status of the external repositories (admin token)
- `ApiPostAdminReloadRepositories` — POST `/api/admin/repositories/reload` — atomically reload the external repositories; on any error the previous state is kept, but phorm becomes not ready; on success it becomes ready (admin token)
- `ApiGetOpenAPI` — GET `/api/openapi.json` — the OpenAPI 3.1 document (no token); built by `PhormOpenAPI` from the hand-written template `src/main/resources/openapi/phorm-openapi.json` plus the phive JSON Schema (`CPhiveResult.JSON_SCHEMA_PATH` from the phive-result jar), whose root and `$defs` become the component schemas `PhiveResult` / `PhiveResult_<name>` with rewritten `$ref`s; `info.version` is `major.minor`, `servers` is the request's context URL, the `/api/admin/` paths are removed if the admin API is disabled. The template alone is not a valid document (dangling `PhiveResult*` refs)
- The admin APIs are only registered if `phorm.api.admin.token` is set; `AbstractAPIInvoker.verifyAdminAuthOrSetForbidden` checks `X-Token` against it
- All APIs are registered in `AppWebAppListener.registerAPIs`. Any new or changed API or response field must be reflected in `phorm-openapi.json`: `AppWebAppListenerAPITest` fails if registered and described `/api/` paths differ, `PhormOpenAPITest` validates the document against the official OAS 3.1 schema (`src/test/resources/openapi/`) and every `src/test/resources/example-responses/*.json` (real captured responses, mapped to a component schema by file name prefix) strictly - every object schema not used in an `allOf` gets `unevaluatedProperties: false`, so undocumented fields fail
- `ApiPostHybridValidate` — POST `/api/hybrid_validate` — validate a ZUGFeRD / Factur-X hybrid PDF: PDF carrier via kaltblut, then the embedded XML (optional `?country=DE|FR|OTHER`; without it the country is auto-detected from the embedded XML via kaltblut's `setReadXmlContext`); the BT-24 of the embedded XML is checked against the XMP profile (`EHybridSpecificationID`), and any problem with the embedded XML is reported in a `hybrid-embedded-xml` layer

### Core Components
- `AppValidator` (`validation/`) — static registry of all `ValidationExecutorSet` instances; loads all phive-rules and phive-rules-legacy in a static initialiser on first use of the class. `AppWebAppListener` triggers that in a background thread (`AppValidatorReadiness.startLoadingInBackground`), so the startup is not delayed. The built-in VES live in the lazily initialised nested class `BuiltinVES` (used to resolve requirements of external VES); they are registered in the public `VESREG` (and thereby loaded) only if `phorm.builtinrules.enabled` is `true` (default). Otherwise they are only loaded if an external VES requires a VES outside its repository, and `false` without `phorm.repositories.file` throws in `initExternalRepositories`, so phorm does not become ready; the same thread then loads the external repositories (`phorm.repositories.file`) via `AppValidator.initExternalRepositories ()`, which throws on any error. `loadExternalRepositories` swaps the external VES atomically under a read-write lock that also guards all registry lookups
- `AppValidatorReadiness` (`validation/`) — non-blocking readiness flag, set by the background thread only after the built-in VES and the external repositories were loaded successfully - on any error it stays `false` (`/ready` replies HTTP 503) and the startup is not aborted; `ApiPostAdminReloadRepositories` sets it to the result of each reload (a failed reload makes it `false`, although the previous VES stay active); it is a separate class, because touching `AppValidator` blocks until all built-in VES are loaded (if they are registered)
- `repo/` — `ExternalVESLoader` reads the ph-diver repository configuration (`ph-diver-repo-config`, namespace `urn:fdc:com:helger:diver:repoconfig:v1.0`) and loads all VES eagerly with phive's `VESLoader` (one per repository; a `requires` that is not in that repository is passed to the `IVESRequirementResolver` of phive (configured via `VESLoaderConfig`), which `AppValidator` backs with `BuiltinVES.VESREG`, all built-in VES - so a requirement resolves within the same repository or against the built-ins, never against another external repository); `RepositoryVESEnumerator` finds the VES via the top-level ToC (`toptoc="diver-xml"` is required). Only `localfs` repositories, only XSD/Schematron VES; duplicate VESIDs (between repositories or against registered built-ins) are errors
- `example-repository/` — example external repository for manual testing (used by `ExampleRepositoryTest`). `example-rules/` is generated from `source/` by `MainCreateExampleRepository` (test sources, run from the project root)
- `PhormDDD` (`ddd/`) — document details determination using the `ddd` library
- `AppConfig` — typed access to `application.properties` settings
- `AppWebAppListener` (`servlet/`) — application lifecycle initialization (extends Photon's `WebAppListener`)

### Servlet Mappings (web.xml)
- `/api/*` → PhotonAPIServlet (REST endpoints)
- `/ping/*` → PingPongServlet (health check)
- `/ready/*` → ReadyServlet (readiness: HTTP 200 `{"ready":true}` or HTTP 503 `{"ready":false}`, no token; used by the Docker `HEALTHCHECK`)
- `/status/*` → StatusServlet
- `/` → RootServlet

### Configuration
- `src/main/resources/application.properties` — main config (debug mode, data path, API token, etc.)
- `src/main/resources/private-application.properties` — local overrides (gitignored, higher priority)
- `application.docker.properties` — Docker-specific overrides
- Config lookup rules: https://github.com/phax/ph-commons/wiki/ph-config

Key settings: `phorm.api.requiredtoken` (X-Token auth value), `phorm.api.admin.token` (admin API X-Token value; admin API disabled if empty), `phorm.repositories.file` (external repository XML; none if empty), `phorm.builtinrules.enabled` (register the built-in rules; default `true`, `false` requires `phorm.repositories.file`), `phorm.api.response.onfailure.http400`, `phorm.api.response.xml.declaration.disabled` (omit the XML declaration in all XML API responses; default `false`, applied via the `PhotonUnifiedResponse` XML writer settings in `AbstractAPIInvoker.apiExecute`; XML responses must therefore be passed as `IMicroDocument` to `aUnifiedResponse.xml (...)` without explicit writer settings), `webapp.datapath` (default: `conf/`).

## Code Conventions

- Package root: `com.helger.phorm`
- Constants classes prefixed with `C` (e.g., `CApp`)
- Nullness annotations from JSpecify (`@NonNull`, `@Nullable`)
- `@Immutable` on stateless utility classes
- The JSON and XML validation results are written by `PhormResultHelper` (`api/`): the phive result format 2.0 (`PhiveResultCreator` + `PhiveJsonCodec` / `PhiveXMLCodec`) plus the fields of the previous format that existing (phive 12) clients need - the tri-state `success` of each layer (without it phive 12 readers drop the layer) and `errorLocationObj`. The top level comes from the format 2.0 codecs, each layer from the format 1.0 codecs of phive (`PhiveJsonCodecV1` / `PhiveXMLCodecV1`, phive 13.0.2) with both error locations per item (JSON: the format 2.0 item with `errorLocationObj` added at the end, XML: the format 1.0 item with `errorLocation` inserted directly after `errorLocationObj`), so that the output stays the one of phorm 3.1.0. Do not use the pure V1 codecs for the whole result - they drop `formatVersion`, the overall `validity`, `sourceDocument` and `errorLocation`, which 3.1.0 clients may use. In JSON the fields are merged into the top-level response object; in XML they are copied without namespace into the envelope `validationResults`, as before. `schemas/phorm-validation-result.xsd` is self-contained; `src/test/resources/example-responses/` holds real responses checked by `ValidationResultSchemaTest`
- API responses support JSON (default), XML (`Accept: application/xml`), and HTML (`Accept: text/html`) based on Accept header; the three validation APIs additionally offer PDF (`Accept: application/pdf`, `PhivePdfHelper` from phive-result-pdf); `/api/get/version` offers JSON (default) and plain text (`Accept: text/plain`) instead
