# Android PTY library

Android-native build of the bun-pty 0.4.11 backend. The upstream source is from commit `a582ae17cc6c41cb890b142c48669936541339c7`. The bundled `portable-pty` 0.8.1 copy disables the unrelated serial-port backend on Android because its dependency does not support that platform. Both upstream license files are included.

The library is experimental and must be tested on Android before release. The build requests 16 KiB LOAD and RELRO alignment for both ABIs, and packaging checks the staged PTY ELF headers. Header checks do not establish Android runtime behavior or the compatibility of other bundled binaries. Rust dependencies are pinned in `Cargo.lock`; their license notices and the Rust runtime's notices must accompany any distribution. This library is separate from OpenCode's persistent-terminal helper.
