/*
 * oc_shim.c — LD_PRELOAD shim emulating close_range(2) for Bun-for-Android.
 *
 * Background
 * ----------
 * Android 12/12L (API 31-32) zygote seccomp policies trap the close_range syscall
 * (SECCOMP_RET_TRAP → SIGSYS). Bun's Android runtime calls close_range(2) through the
 * PLT early in startup (and Bun.spawn paths may call it again); the trap kills the
 * process before it can log anything. The termux-bun project (which repackages the
 * official bun-linux-aarch64-android builds) ships an equivalent shim for the same
 * reason.
 *
 * This library interposes the close_range symbol and implements it by scanning
 * /proc/self/fd and issuing plain close(2) (or fcntl FD_CLOEXEC for
 * CLOSE_RANGE_CLOEXEC) on each descriptor in range. Semantics notes:
 *
 *  - close_range(2) returns 0 when the range contains no open descriptors; so does
 *    this emulation (we only propagate real errors from close/fcntl).
 *  - The real syscall closes atomically w.r.t. other threads; this emulation does
 *    not. Bun's usage (closing inherited fds at startup / in child setup) is
 *    single-threaded at the call sites we observed, so this is acceptable.
 *  - CLOSE_RANGE_UNSHARE is ignored (it only affects the caller's fs/shared table
 *    membership; no known user on Android needs it here).
 *
 * Visibility: only close_range is exported (-fvisibility=hidden + OC_EXPORT).
 */
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <stdlib.h>
#include <string.h>
#include <sys/types.h>
#include <unistd.h>

#define OC_EXPORT __attribute__((visibility("default")))

#ifndef CLOSE_RANGE_CLOEXEC
#define CLOSE_RANGE_CLOEXEC (1U << 1)
#endif
#ifndef CLOSE_RANGE_UNSHARE
#define CLOSE_RANGE_UNSHARE (1U << 2)
#endif
#define OC_UINT_MAX 0xFFFFFFFFU

/* Grow-able array of fds collected from /proc/self/fd. */
struct fd_list {
    int *items;
    size_t len;
    size_t cap;
};

static int fd_list_push(struct fd_list *list, int fd) {
    if (list->len == list->cap) {
        size_t cap = list->cap ? list->cap * 2 : 32;
        int *grown = realloc(list->items, cap * sizeof(int));
        if (grown == NULL) return -1;
        list->items = grown;
        list->cap = cap;
    }
    list->items[list->len++] = fd;
    return 0;
}

/* Read /proc/self/fd once and collect every open fd in [first, last]. */
static int collect_fds(unsigned int first, unsigned int last, struct fd_list *out) {
    out->items = NULL;
    out->len = 0;
    out->cap = 0;

    DIR *dir = opendir("/proc/self/fd");
    if (dir == NULL) return -1;

    int result = 0;
    struct dirent *entry;
    while ((entry = readdir(dir)) != NULL) {
        if (entry->d_name[0] == '.') continue;
        char *end = NULL;
        long value = strtol(entry->d_name, &end, 10);
        if (end == entry->d_name || *end != '\0' || value < 0) continue;
        unsigned int fd = (unsigned int)value;
        if (fd < first || fd > last) continue;
        /* Never close the directory stream we are reading. */
        if (fd == dirfd(dir)) continue;
        if (fd_list_push(out, (int)fd) != 0) {
            result = -1;
            break;
        }
    }
    closedir(dir);
    return result;
}

OC_EXPORT int close_range(unsigned int first, unsigned int last, int flags) {
    if (first > last && last != OC_UINT_MAX) {
        /* Empty range is not an error for the real syscall either. */
        return 0;
    }
    unsigned int effective_last = (last == OC_UINT_MAX) ? OC_UINT_MAX : last;

    struct fd_list list;
    if (collect_fds(first, effective_last, &list) != 0) return -1;

    int saved_errno = 0;
    for (size_t i = 0; i < list.len; i++) {
        int fd = list.items[i];
        if ((flags & CLOSE_RANGE_CLOEXEC) != 0) {
            if (fcntl(fd, FD_CLOEXEC) == -1) saved_errno = errno;
        } else {
            if (close(fd) == -1 && errno != EBADF && errno != EINTR) saved_errno = errno;
        }
    }
    free(list.items);

    if (saved_errno != 0) {
        errno = saved_errno;
        return -1;
    }
    return 0;
}