# Native dependencies

The original Android project uses two Git submodules. This nested research export
contains neither their checkouts nor Git links. Their exact source revisions are in
[native-sources.json](native-sources.json); copies of their root license notices are
under [../notices](../notices).

From the `android` directory, populate the expected directories before compiling:

```sh
git clone --no-checkout https://github.com/cloudflare/cloudflared.git vendor/cloudflared
git -C vendor/cloudflared checkout --detach 66587173e2cd5b2ea6d495e97aec6551e5e18c30
git clone --no-checkout https://github.com/danielealbano/ngrok-java.git vendor/ngrok-java
git -C vendor/ngrok-java checkout --detach f7f662ae3c9fddda282118a287bb94ad877d61e6
git -C vendor/cloudflared rev-parse HEAD
git -C vendor/ngrok-java rev-parse HEAD
```

Use empty destination directories. These commands do not overwrite or reset an existing
checkout. Retain the fetched repositories' own third-party license and NOTICE files.
Do not substitute a current branch for either pin. The upstream Makefile still says
`git submodule update` if sources are absent; use the commands above for this export.

Go, Maven, Cargo, and Gradle then fetch their declared dependencies. These two source
pins do not make the entire dependency graph or build-time DB-IP download hermetic.
No native binary, Maven target directory, Go module cache, or Cargo cache is shipped
in this repository. See [the build guide](../../docs/android-build.md).
