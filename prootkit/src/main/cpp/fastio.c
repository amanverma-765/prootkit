/*
 * Minimal freestanding LD_PRELOAD / /etc/ld.so.preload shim for guest PRoot processes.
 * Turns fsync/fdatasync/sync/syncfs into no-ops to speed up dpkg/apt/npm inside PRoot.
 */
int fsync(int fd) {
    (void)fd;
    return 0;
}

int fdatasync(int fd) {
    (void)fd;
    return 0;
}

void sync(void) {
}

int syncfs(int fd) {
    (void)fd;
    return 0;
}
