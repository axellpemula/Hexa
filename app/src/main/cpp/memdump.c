/*
 * memdump — copy a memory range out of another process via /proc/<pid>/mem.
 *
 * Usage: memdump <pid> <start_hex> <end_hex> <out_path>
 *
 * Reads [start, end) from /proc/<pid>/mem into <out_path> (created 0644).
 * Pages that are not mapped in the target show up as -EIO on read(); those
 * are written as zeros, one page at a time, so the output is always exactly
 * (end - start) bytes and a sparse region never aborts the whole dump.
 *
 * Built as a PIE executable but named libmemdump.so (see CMakeLists.txt) so
 * AGP packages it into the APK and installs it in nativeLibraryDir, from
 * where it can be launched directly (via su) like any other bundled binary.
 */
#define _GNU_SOURCE

#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#define PAGE_SIZE 4096U
#define CHUNK_SIZE (64U * 1024U)

static int write_all(int fd, const uint8_t *buf, size_t len) {
    while (len > 0) {
        ssize_t n = write(fd, buf, len);
        if (n < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        buf += (size_t)n;
        len -= (size_t)n;
    }
    return 0;
}

int main(int argc, char **argv) {
    if (argc != 5) {
        fprintf(stderr, "usage: %s <pid> <start_hex> <end_hex> <out_path>\n", argv[0]);
        return 2;
    }

    char *endp = NULL;
    long pid_l = strtol(argv[1], &endp, 10);
    if (endp == argv[1] || pid_l <= 0) {
        fprintf(stderr, "bad pid: %s\n", argv[1]);
        return 2;
    }
    uint64_t start = strtoull(argv[2], &endp, 16);
    if (endp == argv[2]) {
        fprintf(stderr, "bad start: %s\n", argv[2]);
        return 2;
    }
    uint64_t end = strtoull(argv[3], &endp, 16);
    if (endp == argv[3] || end <= start) {
        fprintf(stderr, "bad range: %s-%s\n", argv[2], argv[3]);
        return 2;
    }

    char mempath[64];
    snprintf(mempath, sizeof(mempath), "/proc/%ld/mem", pid_l);
    int mem = open(mempath, O_RDONLY | O_CLOEXEC);
    if (mem < 0) {
        fprintf(stderr, "open %s: %s\n", mempath, strerror(errno));
        return 1;
    }

    int out = open(argv[4], O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
    if (out < 0) {
        fprintf(stderr, "open %s: %s\n", argv[4], strerror(errno));
        close(mem);
        return 1;
    }
    (void)fchmod(out, 0644);

    uint8_t *buf = (uint8_t *)malloc(CHUNK_SIZE);
    if (buf == NULL) {
        fprintf(stderr, "out of memory\n");
        close(out);
        close(mem);
        return 1;
    }
    static const uint8_t zeros[PAGE_SIZE] = {0};

    uint64_t addr = start;
    int rc = 0;
    while (addr < end) {
        uint64_t remaining = end - addr;
        size_t want = remaining > CHUNK_SIZE ? CHUNK_SIZE : (size_t)remaining;
        ssize_t n = pread(mem, buf, want, (off_t)addr);
        if (n > 0) {
            if (write_all(out, buf, (size_t)n) < 0) {
                fprintf(stderr, "write: %s\n", strerror(errno));
                rc = 1;
                break;
            }
            addr += (uint64_t)n;
            continue;
        }
        if (n < 0 && errno == EINTR) continue;
        /* Unmapped page (-EIO/-EFAULT) or end of readable range: emit one
         * zero page and move on so later mapped pages still get copied. */
        size_t step = remaining < PAGE_SIZE ? (size_t)remaining : PAGE_SIZE;
        if (write_all(out, zeros, step) < 0) {
            fprintf(stderr, "write: %s\n", strerror(errno));
            rc = 1;
            break;
        }
        addr += step;
    }

    free(buf);
    if (close(out) < 0 && rc == 0) {
        fprintf(stderr, "close: %s\n", strerror(errno));
        rc = 1;
    }
    close(mem);
    return rc;
}
