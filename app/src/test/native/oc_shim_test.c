/* Host regression tests; Android/Bun compatibility still needs a real device. */
#define _GNU_SOURCE
#include <assert.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdio.h>
#include <unistd.h>

#ifndef CLOSE_RANGE_UNSHARE
#define CLOSE_RANGE_UNSHARE (1U << 1)
#endif
#ifndef CLOSE_RANGE_CLOEXEC
#define CLOSE_RANGE_CLOEXEC (1U << 2)
#endif

int main(void) {
    int p[2];
    assert(pipe(p) == 0);
    assert(fcntl(p[0], F_SETFD, 0) == 0);
    assert(close_range((unsigned)p[0], (unsigned)p[0], CLOSE_RANGE_CLOEXEC) == 0);
    assert((fcntl(p[0], F_GETFD) & FD_CLOEXEC) != 0);
    assert((fcntl(p[1], F_GETFD) & FD_CLOEXEC) == 0);
    errno = 0;
    assert(close_range((unsigned)p[0], (unsigned)p[0], CLOSE_RANGE_UNSHARE) == -1 && errno == ENOTSUP);
    assert(fcntl(p[0], F_GETFD) >= 0);
    errno = 0;
    assert(close_range(10, 9, 0) == -1 && errno == EINVAL);
    errno = 0;
    assert(close_range(1, 2, 0x4000) == -1 && errno == EINVAL);
    assert(close_range((unsigned)p[0], (unsigned)p[0], 0) == 0);
    errno = 0;
    assert(fcntl(p[0], F_GETFD) == -1 && errno == EBADF);
    assert(fcntl(p[1], F_GETFD) >= 0);
    assert(close(p[1]) == 0);
    assert(close_range(UINT_MAX, UINT_MAX, 0) == 0);
    puts("oc_shim host tests passed");
    return 0;
}
