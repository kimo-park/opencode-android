# LD_PRELOAD shim for the Bun-for-Android runtime.
#
# Why this exists: on Android 12/12L (API 31-32) the zygote seccomp policy traps the
# close_range(2) syscall (SECCOMP_RET_TRAP), and the Bun Android runtime calls
# close_range() at startup to close inherited file descriptors — the trap surfaces as
# SIGSYS and Bun dies before printing anything. The termux-bun project ships the same
# class of shim for the same reason. This library interposes close_range() and
# emulates it with a loop of close(2) (always allowed by every policy).
#
# The shim is only LD_PRELOAD'ed into the server process when
# ServerConfig.shimEnabled is true (default: API 31-32, toggleable in Settings).
cmake_minimum_required(VERSION 3.22.1)
project(oc_shim C)

add_library(ocshim SHARED oc_shim.c)

target_compile_options(ocshim PRIVATE
    -Wall -Wextra -Werror
    -fvisibility=hidden
    -O2
)

# Pure C, no STL, no bionic extras beyond libc.
target_link_options(ocshim PRIVATE -Wl,--exclude-libs,ALL)

# Export only close_range; everything else stays hidden.
set_target_properties(ocshim PROPERTIES
    C_VISIBILITY_PRESET hidden
    OUTPUT_NAME "ocshim"
)