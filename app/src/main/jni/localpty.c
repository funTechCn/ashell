#include <jni.h>
#include <pty.h>
#include <unistd.h>
#include <stdlib.h>
#include <sys/ioctl.h>
#include <termios.h>

JNIEXPORT jint JNICALL
Java_com_ashell_terminal_LocalPty_open(JNIEnv *env, jclass clazz, jint rows, jint cols) {
    struct winsize ws;
    ws.ws_row = (unsigned short) (rows > 0 ? rows : 24);
    ws.ws_col = (unsigned short) (cols > 0 ? cols : 80);
    ws.ws_xpixel = 0;
    ws.ws_ypixel = 0;
    int master = -1;
    pid_t pid = forkpty(&master, NULL, NULL, &ws);
    if (pid < 0) return -1;
    if (pid == 0) {
        setenv("TERM", "xterm-256color", 1);
        setenv("PS1", "$ ", 1);
        setenv("ENV", "/dev/null", 1);
        execl("/system/bin/sh", "sh", "-i", NULL);
        _exit(127);
    }
    return master;
}

JNIEXPORT void JNICALL
Java_com_ashell_terminal_LocalPty_resize(JNIEnv *env, jclass clazz, jint fd, jint rows, jint cols) {
    if (fd < 0 || rows <= 0 || cols <= 0) return;
    struct winsize ws;
    ws.ws_row = (unsigned short) rows;
    ws.ws_col = (unsigned short) cols;
    ws.ws_xpixel = 0;
    ws.ws_ypixel = 0;
    ioctl(fd, TIOCSWINSZ, &ws);
}
