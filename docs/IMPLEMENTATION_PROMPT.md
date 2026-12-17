# Implementation prompt

Give this prompt, unchanged, to both runs (with harness and without harness).
Start both runs from the same commit.

---

Implement http-deck as specified in `docs/DESIGN.md`. Read it fully first; it is the source of truth.

Constraints:
- Java 25, compiled with `javac --release 25`. No external libraries. No Gradle or Maven.
- Build with a JDK 25 or newer. This Mac has JDK 27 at `/opt/homebrew/opt/openjdk`; the default `java` on PATH is 17, so set `JAVA_HOME`.
- Node.js, Python and Go are not available. Do not use them for building, testing or tooling.
- The web UI is plain HTML, CSS and JavaScript with no build step, packaged as jar resources.

Deliverables:
- `build.sh` producing `dist/httpdeck.jar`.
- `test.sh` running all tests with a small self-written test runner.
- `examples/` with `.http` files and env files that run against the fake API used in integration tests.
- A short `README.md` in Korean explaining how to build, serve and run.

Done when every item in section 12 of `docs/DESIGN.md` holds and `./build.sh && ./test.sh` passes.
Report which section 12 items you verified and how, and which you could not verify.
