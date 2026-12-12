/* Experimental bridge: run a guest shell under an APK-packaged PRoot.
 * Not connected to OpenCode yet. PRoot does not provide security isolation. */
#define _XOPEN_SOURCE 700
#define _POSIX_C_SOURCE 200809L
#include <errno.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <sys/stat.h>

static int safe_path(const char *s) {
    return s && s[0] == '/' && s[1] && !strpbrk(s, ":\r\n") && strlen(s) < PATH_MAX;
}
static int is_type(const char *path, int directory) {
    struct stat st;
    if (stat(path, &st)) return 0;
    return directory ? S_ISDIR(st.st_mode) : S_ISREG(st.st_mode);
}
static int option(char *dest, size_t cap, const char *prefix, const char *value) {
    int n = snprintf(dest, cap, "%s%s", prefix, value);
    return n > 0 && (size_t)n < cap;
}
int main(int argc, char **argv) {
    const char *proot = getenv("OC_LINUX_PROOT"), *loader = getenv("OC_LINUX_LOADER");
    const char *rootfs = getenv("OC_LINUX_ROOTFS"), *tmp = getenv("OC_LINUX_TMP"), *workspace = getenv("OC_LINUX_WORKSPACE");
    const char *dns = getenv("OC_LINUX_DNS");
    char cwd[PATH_MAX], cwd_real[PATH_MAX], workspace_real[PATH_MAX];
    if (argc < 1 || argc > 1024 || !safe_path(proot) || !safe_path(loader) || !safe_path(rootfs) ||
        !safe_path(tmp) || !safe_path(workspace) || !is_type(proot, 0) || !is_type(loader, 0) ||
        !is_type(rootfs, 1) || !is_type(tmp, 1) || !is_type(workspace, 1) ||
        !getcwd(cwd, sizeof cwd) || !realpath(cwd, cwd_real) || !realpath(workspace, workspace_real) ||
        !safe_path(cwd_real) || !safe_path(workspace_real)) {
        fputs("Linux environment is not ready or has an invalid path.\n", stderr); return 126;
    }
    size_t length = strlen(workspace_real);
    if (strncmp(cwd_real, workspace_real, length) || (cwd_real[length] != '\0' && cwd_real[length] != '/')) {
        fputs("Working directory is outside the configured workspace.\n", stderr); return 126;
    }
    char root_opt[PATH_MAX + 16], cwd_opt[PATH_MAX + 16], bind_opt[2 * PATH_MAX + 16], dns_opt[PATH_MAX + 32];
    if (dns && (!safe_path(dns) || !is_type(dns, 0) ||
        snprintf(dns_opt, sizeof dns_opt, "--bind=%s:/etc/resolv.conf", dns) >= (int)sizeof dns_opt)) {
        fputs("Linux DNS configuration is invalid.\n", stderr); return 126;
    }
    if (!option(root_opt, sizeof root_opt, "--rootfs=", rootfs) || !option(cwd_opt, sizeof cwd_opt, "--cwd=", cwd_real) ||
        snprintf(bind_opt, sizeof bind_opt, "--bind=%s:%s", workspace_real, workspace_real) >= (int)sizeof bind_opt) {
        fputs("Linux environment path is too long.\n", stderr); return 126;
    }
    if (setenv("PROOT_LOADER", loader, 1) || setenv("PROOT_TMP_DIR", tmp, 1) ||
        setenv("HOME", "/root", 1) || setenv("USER", "root", 1) || setenv("TMPDIR", "/tmp", 1) ||
        setenv("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", 1)) {
        fputs("Could not prepare Linux environment.\n", stderr); return 126;
    }
    unsetenv("LD_PRELOAD"); unsetenv("LD_LIBRARY_PATH"); unsetenv("OPENCODE_PASSWORD");
    /* Preserve argument boundaries. The caller already selected shell semantics. */
    size_t count = (size_t)argc + 14;
    char **args = calloc(count, sizeof *args);
    if (!args) { fputs("Out of memory.\n", stderr); return 126; }
    size_t n = 0;
    args[n++] = (char *)proot; args[n++] = root_opt; args[n++] = cwd_opt;
    args[n++] = "-0"; args[n++] = "--kill-on-exit"; args[n++] = "--link2symlink";
    args[n++] = "--bind=/dev"; args[n++] = "--bind=/proc"; args[n++] = "--bind=/sys";
    args[n++] = bind_opt;
    if (dns) args[n++] = dns_opt;
    args[n++] = "/bin/bash";
    for (int i = 1; i < argc; i++) args[n++] = argv[i];
    args[n] = NULL;
    execv(proot, args);
    fprintf(stderr, "Could not start Linux environment: %s\n", strerror(errno));
    free(args); return 126;
}
