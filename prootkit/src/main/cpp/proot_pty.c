#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

static void close_inherited_fds(void) {
    DIR* dir = opendir("/proc/self/fd");
    if (dir) {
        int dfd = dirfd(dir);
        struct dirent* ent;
        while ((ent = readdir(dir)) != NULL) {
            if (ent->d_name[0] < '0' || ent->d_name[0] > '9') continue;
            int fd = atoi(ent->d_name);
            if (fd > STDERR_FILENO && fd != dfd) {
                close(fd);
            }
        }
        closedir(dir);
        return;
    }
    long max_fd = sysconf(_SC_OPEN_MAX);
    if (max_fd < 0 || max_fd > 4096) max_fd = 1024;
    for (int fd = STDERR_FILENO + 1; fd < (int)max_fd; ++fd) {
        close(fd);
    }
}

static void free_strv(char** arr, int count) {
    if (!arr) return;
    for (int i = 0; i < count; ++i) free(arr[i]);
    free(arr);
}

static char** copy_jstring_array(JNIEnv* env, jobjectArray jarr, int* out_len) {
    if (!jarr) {
        *out_len = 0;
        char** empty = (char**)calloc(1, sizeof(char*));
        return empty;
    }
    jsize n = (*env)->GetArrayLength(env, jarr);
    char** res = (char**)calloc((size_t)n + 1, sizeof(char*));
    if (!res) return NULL;
    for (jsize i = 0; i < n; ++i) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, jarr, i);
        const char* utf = s ? (*env)->GetStringUTFChars(env, s, NULL) : "";
        res[i] = strdup(utf ? utf : "");
        if (s && utf) (*env)->ReleaseStringUTFChars(env, s, utf);
        if (s) (*env)->DeleteLocalRef(env, s);
        if (!res[i]) {
            free_strv(res, i);
            return NULL;
        }
    }
    *out_len = (int)n;
    return res;
}

JNIEXPORT jintArray JNICALL
Java_com_ark_proot_ProotPtyNative_createSubprocess(
    JNIEnv* env, jclass clazz,
    jstring jcmd, jstring jcwd, jobjectArray jargv, jobjectArray jenvp,
    jint rows, jint cols) {
    (void)clazz;
    const char* cmd = (*env)->GetStringUTFChars(env, jcmd, NULL);
    const char* cwd = jcwd ? (*env)->GetStringUTFChars(env, jcwd, NULL) : NULL;
    int argc = 0, envc = 0;
    char** argv = copy_jstring_array(env, jargv, &argc);
    char** envp = copy_jstring_array(env, jenvp, &envc);

    if (!cmd || !argv || !envp) {
        if (cmd) (*env)->ReleaseStringUTFChars(env, jcmd, cmd);
        if (cwd) (*env)->ReleaseStringUTFChars(env, jcwd, cwd);
        free_strv(argv, argc);
        free_strv(envp, envc);
        return NULL;
    }

    int ptm = open("/dev/ptmx", O_RDWR | O_CLOEXEC);
    if (ptm < 0 || grantpt(ptm) != 0 || unlockpt(ptm) != 0) {
        if (ptm >= 0) close(ptm);
        (*env)->ReleaseStringUTFChars(env, jcmd, cmd);
        if (cwd) (*env)->ReleaseStringUTFChars(env, jcwd, cwd);
        free_strv(argv, argc);
        free_strv(envp, envc);
        return NULL;
    }

    char pts_name[128];
    if (ptsname_r(ptm, pts_name, sizeof(pts_name)) != 0) {
        close(ptm);
        (*env)->ReleaseStringUTFChars(env, jcmd, cmd);
        if (cwd) (*env)->ReleaseStringUTFChars(env, jcwd, cwd);
        free_strv(argv, argc);
        free_strv(envp, envc);
        return NULL;
    }

    struct termios tios;
    if (tcgetattr(ptm, &tios) == 0) {
        tios.c_iflag |= IUTF8;
        tios.c_iflag &= ~(IXON | IXOFF);
        tcsetattr(ptm, TCSANOW, &tios);
    }

    struct winsize ws = {
        .ws_row = (unsigned short)(rows > 0 ? rows : 24),
        .ws_col = (unsigned short)(cols > 0 ? cols : 80),
        .ws_xpixel = 0,
        .ws_ypixel = 0
    };
    ioctl(ptm, TIOCSWINSZ, &ws);

    pid_t pid = fork();
    if (pid < 0) {
        close(ptm);
        (*env)->ReleaseStringUTFChars(env, jcmd, cmd);
        if (cwd) (*env)->ReleaseStringUTFChars(env, jcwd, cwd);
        free_strv(argv, argc);
        free_strv(envp, envc);
        return NULL;
    }

    if (pid == 0) {
        sigset_t set;
        sigemptyset(&set);
        sigprocmask(SIG_SETMASK, &set, NULL);
        for (int s = 1; s < NSIG; ++s) signal(s, SIG_DFL);

        close(ptm);
        setsid();

        int pts = open(pts_name, O_RDWR);
        if (pts < 0) _exit(126);
        ioctl(pts, TIOCSCTTY, 0);
        dup2(pts, STDIN_FILENO);
        dup2(pts, STDOUT_FILENO);
        dup2(pts, STDERR_FILENO);
        if (pts > STDERR_FILENO) close(pts);
        close_inherited_fds();

        if (cwd && cwd[0]) chdir(cwd);
        execve(cmd, argv, envp);
        _exit(127);
    }

    (*env)->ReleaseStringUTFChars(env, jcmd, cmd);
    if (cwd) (*env)->ReleaseStringUTFChars(env, jcwd, cwd);
    free_strv(argv, argc);
    free_strv(envp, envc);

    jint out_vals[2] = { (jint)pid, (jint)ptm };
    jintArray out = (*env)->NewIntArray(env, 2);
    if (out) (*env)->SetIntArrayRegion(env, out, 0, 2, out_vals);
    return out;
}

JNIEXPORT void JNICALL
Java_com_ark_proot_ProotPtyNative_setWindowSize(
    JNIEnv* env, jclass clazz, jint fd, jint rows, jint cols) {
    (void)env;
    (void)clazz;
    if (fd < 0) return;
    struct winsize ws = {
        .ws_row = (unsigned short)(rows > 0 ? rows : 24),
        .ws_col = (unsigned short)(cols > 0 ? cols : 80),
        .ws_xpixel = 0,
        .ws_ypixel = 0
    };
    ioctl(fd, TIOCSWINSZ, &ws);
}

JNIEXPORT jint JNICALL
Java_com_ark_proot_ProotPtyNative_waitFor(JNIEnv* env, jclass clazz, jint pid) {
    (void)env;
    (void)clazz;
    if (pid <= 0) return -1;
    int status = 0;
    while (waitpid((pid_t)pid, &status, 0) < 0) {
        if (errno != EINTR) return -1;
    }
    if (WIFEXITED(status)) return (jint)WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return (jint)(128 + WTERMSIG(status));
    return -1;
}

JNIEXPORT void JNICALL
Java_com_ark_proot_ProotPtyNative_killProcess(JNIEnv* env, jclass clazz, jint pid, jint sig) {
    (void)env;
    (void)clazz;
    if (pid <= 0) return;
    kill(-(pid_t)pid, sig);
    kill((pid_t)pid, sig);
}
