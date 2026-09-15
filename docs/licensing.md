# Licensing and attribution

The repository's new contributions use its root license. That does not replace the
licenses of inherited Android source, tooling, model/data inputs, dependencies, or
third-party apps. This release contains source, documentation and selected app results;
it does not distribute an Android APK, SDK, emulator image, model, or dataset.

## Android source

The Android tree derives from Daniele Salvatore Albano's
[Android Remote Control MCP at `16f39717`](https://github.com/danielealbano/android-remote-control-mcp/tree/16f39717ce0969aa81a4ec132ba1cad861ba46cc).
Its [MIT license at that revision](https://raw.githubusercontent.com/danielealbano/android-remote-control-mcp/16f39717ce0969aa81a4ec132ba1cad861ba46cc/LICENSE.md)
is preserved verbatim in [android/LICENSE.md](../android/LICENSE.md), including the
upstream copyright notice. File comments and source attribution remain in place.
[SOURCE-INVENTORY.json](../android/SOURCE-INVENTORY.json) identifies the copied files
and which differ from that upstream revision. Phone Use is a modified project;
neither upstream authors nor the service providers are presented as its endorsers.

## Tooling and native libraries

| Component | Exact source / terms | What this export includes |
|---|---|---|
| Gradle wrapper | Apache 2.0; the wrapper JAR has its own `META-INF/LICENSE` | Standard checked-in bootstrap JAR and launchers; the embedded license is also copied to [gradle-wrapper-LICENSE](../android/notices/gradle-wrapper-LICENSE). No Gradle distribution/cache. |
| cloudflared | [`66587173`, Apache 2.0](https://raw.githubusercontent.com/cloudflare/cloudflared/66587173e2cd5b2ea6d495e97aec6551e5e18c30/LICENSE) | Source pin and unchanged [root license](../android/notices/cloudflared-LICENSE); no checkout or executable. |
| ngrok-java fork | [`f7f662ae`, Apache 2.0 or MIT at the recipient's option](https://raw.githubusercontent.com/danielealbano/ngrok-java/f7f662ae3c9fddda282118a287bb94ad877d61e6/LICENSE) | Source pin and unchanged [dual-license notice](../android/notices/ngrok-java-LICENSE); no checkout, JAR, or JNI binary. |

The standard wrapper JAR is retained as the build bootstrap, following
[Gradle's wrapper guidance](https://docs.gradle.org/current/userguide/gradle_wrapper.html).
It is the only compiled build tool included; its SHA-256 is
`7d3a4ac4de1c32b59bc6a4eb8ecb8e612ccd0cf1ae1e99f66902da64df296172`.
Its Apache license is not replaced by MIT.

Fetching the native repositories also fetches their third-party code and notices.
Keep those notices and comply with the corresponding terms if redistributing those
sources or binaries. Neither pinned native repository has a root `NOTICE` file at
the inspected revision; cloudflared does contain notices within its vendored Go
dependencies. Those dependencies are not copied into this repository.

Gradle, Maven, Cargo, and Go resolve additional components under their respective
licenses. The GMS flavor uses Google Play services, governed by Google's terms,
and is not made open source by this repository's MIT license. Android SDK/NDK and
emulator downloads have separate terms. A future APK distribution needs a review of
the resolved binary dependency notices: upstream packaging excludes several
`META-INF` license resources, so the presence of the source license alone is not a
complete binary attribution bundle. No such APK redistribution is made here.

## Model and data inputs

- **DB-IP City Lite:** the build downloads and transforms IP geolocation data from
  [DB-IP](https://db-ip.com/db/download/ip-to-city-lite), which requires attribution
  under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). The existing build
  script attribution and About-screen credit are retained. No DB-IP database is
  exported. The small checked-in location-reader test fixture is synthetic and has a
  source generator; it is not a dump of the downloaded database.
- **Privacy model/tokenizer:** runtime downloads are pinned in `PrivacyModelAssets.kt`
  to ai4privacy revision `83ef30d5e7c9d113ad80ce745b564cdd2320c5d5`. The
  [model card at that revision](https://huggingface.co/ai4privacy/llama-ai4privacy-multilingual-categorical-anonymiser-openpii/blob/83ef30d5e7c9d113ad80ce745b564cdd2320c5d5/README.md)
  declares MIT. A separate `LICENSE` file at that pin returned 404 during this audit.
  The export omits the model and tokenizer assets and retains their upstream
  attribution in the app. The omitted upstream tokenizer test file had SHA-256
  `0fbc4b301f66140918457bbf6f801576ea0e677ca80cb50bf204afe7d295dbf4`
  in the working checkout; line endings can differ from a downloaded copy.
- **Optional privacy benchmark dataset:** the
  [pinned ai4privacy dataset card](https://huggingface.co/datasets/ai4privacy/open-pii-masking-500k-ai4privacy/blob/506996d625ed970a0063432daf6007cf4a3a48e3/README.md)
  lists CC BY 4.0 but also expressly requires Llama Community License, attribution,
  and acceptable-use terms because of its generation pipeline. It must not be
  described as unconditionally MIT or CC-only. The benchmark download reference
  remains for research reproduction; the dataset and cached results are not included.
  Review the linked card and license folder before downloading, using, or distributing it.
- **Other test data:** the hand-written/synthetic benchmark corpus and generated
  tokenizer parity cases are upstream test source, retained with upstream attribution.
  They are not account captures from this research session.

The tracked upstream Simple Mobile Tools calculator APK is omitted. The Android E2E
test source identifies its package, but a binary without a verified corresponding
source/license bundle is not being republished under this project's license. The
[build guide](android-build.md) makes that optional test prerequisite explicit.

License sources were inspected on 2026-09-15. This is a scoped redistribution audit of
what this repository includes, not a certification of every future dependency graph,
downloaded model/dataset, binary build, or service's terms. Original notices take
precedence over this summary.
