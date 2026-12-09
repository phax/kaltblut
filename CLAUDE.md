# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this project is

Kaltblut is a Java toolkit for **ZUGFeRD / Factur-X** hybrid invoices that does three things:
detect the flavor/profile of a hybrid PDF, extract the embedded XML and supporting attachments,
and validate the carrier-side (PDF-side) specification rules — including PDF/A-3 conformance via
veraPDF.

What it is **not**: XML business-rule validation (EN 16931 cardinalities, code lists, KoSIT
XRechnung rules) and PDF creation/embedding are explicitly out of scope. For XML rules, use
[phive-rules-zugferd](https://github.com/phax/phive-rules).

The per-version requirements analysis under `docs/` (and especially
`docs/comparison.md`) is the source of truth for which carrier rules apply per
ZUGFeRD/Factur-X generation — consult it before changing detection, extraction, or BR-HYBRID-*
validation logic.

## Build & test

Requires Java 17+ and Maven. Standard Maven from the repo root operates on all modules:

```shell
mvn clean install           # full build + tests, installs to local repo
mvn clean package           # build + tests, no install (also produces the CLI fat JAR)
mvn -pl kaltblut-core test  # tests for a single module
mvn -pl kaltblut-core -Dtest=HybridValidatorTest test            # single test class
mvn -pl kaltblut-core -Dtest=HybridValidatorTest#testFoo test    # single test method
```

CI (`.github/workflows/maven.yml`) builds on JDK 17, 21, and 25; 17 is the deploy target.

The CLI fat JAR comes out of `mvn clean package` at
`kaltblut-cli/target/kaltblut-cli-full.jar`. Main class is
`com.helger.kaltblut.cli.KaltblutMain`; subcommands are `inspect`, `extract`, `attachments`,
`validate`.

Docker image `phelger/kaltblut` of the CLI: `kaltblut-cli/Dockerfile` (Temurin 25 JRE, working
directory `/data`) built with `docker/build-all.sh [version]` (released versions only; the
default version is a constant in the script - bump it on release). The Dockerfile
(build argument `VERSION`, required) always downloads `kaltblut-cli-<version>-shaded.jar` from the
GitHub release of the tag `kaltblut-parent-pom-<version>`, so that asset must be attached to every
release. Never build an image from the local `target/` - local files (e.g. private configuration)
would end up in a public image. The image build has a training run for the JDK 25 AOT cache (`-XX:AOTCacheOutput`, used via `-XX:AOTCache` in the `ENTRYPOINT`; its JVM options must stay identical to those of the `ENTRYPOINT`), with `kaltblut-testfiles/.../zugferd/2.0.1/zugferd_2p0_EN16931_Einfach.pdf` downloaded from the release tag on GitHub - moving or renaming them breaks the image build.

## Module layout & dependency direction

Four modules, strictly layered (parent POM at repo root), plus `kaltblut-bom`:

```
kaltblut-testfiles   ← classpath-resource locator + sample PDFs (test-scope dep of others)
        ↑
kaltblut-core        ← library: source / model / inspect / extract / validate / pdfbox
        ↑                                                              ↑
kaltblut-verapdf     ← veraPDF-backed IPdfA3ValidatorSPI               │
        ↑                                                              │
kaltblut-cli         ← picocli command-line client, depends on both ───┘
```

- `kaltblut-core` has zero dependency on veraPDF; it discovers a PDF/A-3 validator via
  `ServiceLoader<IPdfA3ValidatorSPI>`. If no implementation is on the classpath, validation
  records a single `INFORMATION` finding and proceeds.
- `kaltblut-verapdf` registers `VeraPdfA3ValidatorSPI` via
  `META-INF/services/com.helger.kaltblut.core.validate.IPdfA3ValidatorSPI`. It uses the veraPDF
  `-jakarta` artifact line (JAXB 4.x / `jakarta.xml.bind`) — do **not** introduce the legacy
  `javax.xml.bind` 2.x line.
- `kaltblut-bom` is a standalone BOM (own parent `com.helger:parent-pom`, no reference to the
  Kaltblut parent POM) listing `kaltblut-testfiles`, `kaltblut-core` and `kaltblut-verapdf`. When a
  new library module is added, add it to the BOM as well.
- `kaltblut-testfiles` exposes `KaltblutTestFiles.*` constants pointing at one representative PDF
  per spec generation under `external/zugferd/`. New tests should reuse these rather than
  ship new sample PDFs.

## Core architecture (kaltblut-core)

Package map under `com.helger.kaltblut.core`:

| Package    | Role                                                                                       |
| ---------- | ------------------------------------------------------------------------------------------ |
| `source`   | `IHybridSource` + `HybridSource` factories. Byte-array-centric input abstraction.          |
| `model`    | Immutable value objects: `EZugferdFlavor`, `EZugferdProfile`, `EAFRelationship`, `EZugferdCountry`, `HybridMetadata`, `HybridAttachment`, `HybridXmlContext`. |
| `pdfbox`   | `HybridDocument` — internal PDFBox 3 wrapper that opens the PDF once and exposes XMP + `/AF` data. The only package that touches `org.apache.pdfbox.*`. |
| `inspect`  | Tier 1 — `HybridInspector` (flavor detection + XMP metadata), opt-in `HybridXmlContextReader` (the only code that parses the invoice XML; identifiers only). |
| `extract`  | Tier 2 — `HybridExtractor` (invoice XML, named attachment, full attachment list).          |
| `validate` | Tier 3 — `HybridValidator`, `HybridValidatorSettings`, `HybridValidationResult`, `HybridFinding`, `EHybridSeverity`, `IPdfA3ValidatorSPI`. |

Conceptual flow: caller builds an `IHybridSource` (one of seven factories on `HybridSource` —
file / path / bytes / ByteBuffer / URL / InputStream / classpath), then passes it to an
inspector/extractor/validator. All public entry points take `IHybridSource`; PDFBox is an
implementation detail behind `HybridDocument` and never appears in the public API.

Key design choices to preserve:

- **`IHybridSource` is byte-array-centric**: the contract is `byte[] getBytes()` plus
  diagnostic `getSize()` / `getName()`. PDFBox 3 needs random access and every operation
  eventually needs the full PDF in memory, so single-read inputs aren't worth a parallel
  streaming API. Implementations may read lazily and cache; callers must not mutate the returned
  array.
- **Model classes are immutable value objects.** Mutability lives only in
  `HybridValidatorSettings` (configuration) and the `HybridValidator` itself (which is
  `@NotThreadSafe`).
- **PDF/A-3 validation is pluggable** via `IPdfA3ValidatorSPI` + `ServiceLoader`. Only the
  first registered implementation is used.
- **BR-HYBRID-* rule set is selected by a reference date** (`EHybridRuleSet`,
  `HybridValidatorSettings.setReferenceDate`, default: today): `ZUGFERD_2_3_2` (the rules as
  first numbered in Factur-X 1.07.2 / ZUGFeRD 2.3.2, unchanged up to 2.5.2) until 2027-01-03,
  `ZUGFERD_2_6` (Factur-X 1.10) from 2027-01-04. Earlier generations expressed the same
  requirements in prose; the validator applies them uniformly. Every rule change of a new
  release must be gated on the rule set, never applied unconditionally. Tests pin the reference
  date, so that they do not change behaviour when a rule set becomes effective. Country-specific
  variants exist (BR-HYBRID-DE-*, BR-HYBRID-FR-*) driven by `EZugferdCountry`.
- BR-FX-DE-03 (`setApplyDeDowngrade`) downgrades the PDF/A-3 errors up to 2.5.2, but the
  BR-HYBRID-03 to -09, -14, -17 and -21 errors from 2.6. An auto-detected country
  (`setReadXmlContext`) triggers it only if the seller is in DE and the buyer is in DE or unknown.

## Telemetry (tracing)

The library is instrumented with **ph-telemetry** (`com.helger.telemetry:ph-telemetry`), a
vendor-neutral tracing facade. `kaltblut-core` and `kaltblut-verapdf` depend only on the facade —
no OpenTelemetry on their classpath. When no tracer SPI is registered every span is a cheap no-op,
so the library emits spans unconditionally. Because the public entry points throw `IOException`,
instrumentation uses `Telemetry.withSpanThrowing (...)` / `startSpan (...)` (checked-exception
variants), never the plain `withSpan`.

Spans (nest via OTel thread-local context into a waterfall):

| Span | Where | Kind |
| ---- | ----- | ---- |
| `kaltblut.inspect` | `HybridInspector.readMetadata` | INTERNAL |
| `kaltblut.extract` | `HybridExtractor` (3 funnels; `operation` attr) | INTERNAL |
| `kaltblut.validate` + `.brhybrid` | `HybridValidator.validate` | INTERNAL |
| `kaltblut.xmlcontext` | `HybridXmlContextReader.readXmlContext` | INTERNAL |
| `kaltblut.source.read` | `HybridDocument.open` → `getBytes` | CLIENT |
| `kaltblut.pdf.open` | `HybridDocument.open` → `Loader.loadPDF` | INTERNAL |
| `kaltblut.xmp.parse` | `HybridDocument._doReadMetadata` | INTERNAL |
| `kaltblut.attachments.extract` | `HybridDocument._doListAttachments` | INTERNAL |
| `kaltblut.pdf.text` | `HybridDocument.getAllPageNumbersWithoutText` | INTERNAL |
| `kaltblut.pdfa3.validate` + `.parse` / `.check` | `VeraPdfA3ValidatorSPI` | CLIENT |

The real OpenTelemetry backend lives only at the deployment boundary (`kaltblut-cli`): it pulls
`ph-telemetry-otel` + the OTel SDK, registers `KaltblutOtelTracerSPI` via
`META-INF/services/com.helger.telemetry.ITelemetryTracerSPI`, and installs the SDK in
`KaltblutMain` **only when opted in** via `-Dotel.enabled=true` or `OTEL_ENABLED=true` (all
endpoint/exporter config comes from the standard `OTEL_*` env vars). The SDK must be installed
before the first span because the ph-telemetry-otel binding caches the resolved tracer on first
use.

The instrumentation scope is defined in `CKaltblutOtel`: name `com.helger.kaltblut`, version from
`CKaltblutVersion.BUILD_VERSION` (do not hardcode the version).

## Coding conventions specific to this codebase

The user's global rules (`~/.claude/rules/`) define naming and formatting conventions
(Hungarian notation, `m_`/`s_` field prefixes, space before parens, ID always uppercase, etc.).
Project-specific points on top of those:

- **ph-commons is the standard library.** Use `ICommonsList` / `CommonsArrayList`, `ValueEnforcer`,
  `StreamHelper`, etc. Do not introduce Guava or Apache Commons Collections as alternatives.
- **JSpecify annotations** (`@NonNull`, `@Nullable`) — not `javax.annotation.*`, not Lombok.
- **`@ReturnsMutableCopy`** when returning collections so callers know they own the result.
- **Logger pattern**: `private static final Logger LOGGER = LoggerFactory.getLogger (X.class);`
  with inline string concatenation (no SLF4J `{}` placeholders). See the global naming rule.
- **Apache 2.0 license header** on every Java file (copyright Philip Helger, 2026).
- **No `serialVersionUID`** anywhere.
- **No `@Override` on interface methods** — only on overrides of concrete/abstract superclass
  methods or default-method overrides.

## Working on requirements / cross-version logic

When changing detection, extraction, or BR-HYBRID-* validation behaviour, cross-check against
`docs/comparison.md` (the cross-version master table) and the relevant per-version
file (`docs/<version>.md`). The README's "Supported Versions" table is a quick
summary of XMP namespace ↔ embedded-XML-filename mappings — keep it in sync if you change either.

## Releases & versioning

Current version is `1.0.1-SNAPSHOT` (parent POM). Parent: `com.helger:parent-pom:3.2.0`.
Snapshots are deployed by CI from JDK 17 builds on push via the `release-snapshot` profile.
