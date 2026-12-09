/*
 * Optional close_range interposer for the Android Bun runtime.
 *
 * This is a bounded-semantics fallback, not an atomic replacement for the kernel
 * syscall: the open-fd list can change between enumeration and operation. It must
 * not be used where other threads concurrently create, close, or reuse fds.
 * CLOSE_RANGE_UNSHARE cannot be emulated safely and is explicitly rejected.
 * Its actual interaction with the bundled Bun on Android still requires device
 * testing; a successful native build or host test does not prove compatibility.
 */
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdint.h>
#include <stdlib.h>
#include <unistd.h>

#define OC_EXPORT __attribute__((visibility("default")))

#ifndef CLOSE_RANGE_UNSHARE
#define CLOSE_RANGE_UNSHARE (1U << 1)
#endif
#ifndef CLOSE_RANGE_CLOEXEC
#define CLOSE_RANGE_CLOEXEC (1U << 2)
#endif

struct fd_list {
    int *items;
    size_t len;
    size_t cap;
};

static int fd_list_push(struct fd_list *list, int fd) {
    if (list->len == list->cap) {
        if (list->cap > SIZE_MAX / 2 / sizeof(int)) { errno = ENOMEM; return -1; }
        size_t cap = list->cap ? list->cap * 2 : 32;
        int *grown = realloc(list->items, cap * sizeof(int));
        if (grown == NULL) return -1;
        list->items = grown;
        list->cap = cap;
    }
    list->items[list->len++] = fd;
    return 0;
}

static int collect_fds(unsigned int first, unsigned int last, struct fd_list *out) {
    *out = (struct fd_list){0};
    DIR *dir = opendir("/proc/self/fd");
    if (dir == NULL) return -1;
    int failure = 0;
    for (;;) {
        errno = 0;
        struct dirent *entry = readdir(dir);
        if (entry == NULL) { failure = errno; break; }
        if (entry->d_name[0] == '.') continue;
        char *end = NULL;
        errno = 0;
        long value = strtol(entry->d_name, &end, 10);
        if (errno || end == entry->d_name || *end != '\0' || value < 0 || value > INT_MAX) continue;
        unsigned int fd = (unsigned int)value;
        if (fd < first || fd > last || (int)fd == dirfd(dir)) continue;
        if (fd_list_push(out, (int)fd) != 0) { failure = errno; break; }
    }
    if (closedir(dir) != 0 && !failure) failure = errno;
    if (failure) { free(out->items); out->items = NULL; errno = failure; return -1; }
    return 0;
}

OC_EXPORT int close_range(unsigned int first, unsigned int last, int flags) {
    if (first > last || ((unsigned int)flags & ~(CLOSE_RANGE_CLOEXEC | CLOSE_RANGE_UNSHARE))) {
        errno = EINVAL;
        return -1;
    }
    if ((flags & CLOSE_RANGE_UNSHARE) != 0) {
        errno = ENOTSUP; /* Never pretend the fd table was unshared. */
        return -1;
    }
    struct fd_list list;
    if (collect_fds(first, last, &list) != 0) return -1;

    int failure = 0;
    for (size_t i = 0; i < list.len; i++) {
        int fd = list.items[i];
        if ((flags & CLOSE_RANGE_CLOEXEC) != 0) {
            int old = fcntl(fd, F_GETFD);
            if (old < 0) {
                if (errno != EBADF) failure = errno;
            } else if (fcntl(fd, F_SETFD, old | FD_CLOEXEC) < 0 && errno != EBADF) {
                failure = errno;
            }
        } else if (close(fd) < 0 && errno != EBADF && errno != EINTR) {
            failure = errno;
        }
    }
    free(list.items);
    if (failure) { errno = failure; return -1; }
    return 0;
}
