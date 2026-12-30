/*
 * thor/native/thor_lock_pc.c: playing together on a PC, for tests only
 * (-DICO_THOR_LOCK_PC=ON, thor/tools/lockstep.py). ICO_THOR_LOCK is
 * "host:PORT" or "join:PORT": the game connects to that port of this
 * computer, each message with its size in four bytes before it.
 * ICO_THOR_LOCK_AT is the Main tick to begin at.
 */
#include <arpa/inet.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <math.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

#include "../../port/platform/trace_host.h"
#include "../render/thor_ghosts.h"
#include "thor_live.h"
#include "thor_lock.h"

static int s_socket = -1;

static void out(const void *message, size_t size)
{
    unsigned char all[4 + THOR_LOCK_MESSAGE];
    const uint32_t n = (uint32_t)size;
    size_t at = 0;

    memcpy(all, &n, 4);
    memcpy(all + 4, message, size);
    while (at < size + 4) {
        const ssize_t w = send(s_socket, all + at, size + 4 - at, MSG_NOSIGNAL);

        if (w <= 0) {
            return;
        }
        at += (size_t)w;
    }
}

static int all(void *to, size_t size)
{
    return recv(s_socket, to, size, MSG_WAITALL) == (ssize_t)size;
}

static void *run(void *words)
{
    static unsigned char message[THOR_LOCK_MESSAGE];
    const char *how = words, *when = getenv("ICO_THOR_LOCK_AT"),
               *ahead = getenv("ICO_THOR_LOCK_DELAY");
    struct sockaddr_in to = {.sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK)};
    const int one = 1;
    uint32_t n;

    while (ico_host_main_ticks() < (when ? strtoul(when, NULL, 10) : 1ul)) {
        usleep(5000);
    }
    to.sin_port = htons((uint16_t)atoi(how + 5));
    s_socket = socket(AF_INET, SOCK_STREAM, 0);
    if (connect(s_socket, (struct sockaddr *)&to, sizeof to) != 0) {
        perror("thor: together");
        return NULL;
    }
    setsockopt(s_socket, IPPROTO_TCP, TCP_NODELAY, &one, sizeof one);
    if (!all(message, 1)) { /* a byte once both are there */
        return NULL;
    }
    thor_lock_begin(how[0] == 'h', ahead ? atoi(ahead) : 4, out);
    while (all(&n, 4) && n <= sizeof message && all(message, n)) {
        thor_lock_take(message, n);
    }
    thor_lock_end();
    return NULL;
}

/* ICO_THOR_GHOST: a ghost that walks round Ico, Yorda behind it, to look at; "stand": both still beside him, close together */
static void *haunt(void *nothing)
{
    ThorGhost g = {.id = 1, .bright = 1.0f, .girl = 1.0f, .speed = 250.0f};
    const int still = strcmp(getenv("ICO_THOR_GHOST"), "stand") == 0;
    float v[THOR_VALUES], a = 0.0f;

    for (;;) {
        usleep(33000);
        thor_live_read(v);
        a += 0.04f;
        g.at[0] = v[THOR_X] + 200.0f * sinf(a);
        g.at[1] = v[THOR_Y];
        g.at[2] = v[THOR_Z] + 200.0f * cosf(a);
        g.turn = a + 1.5708f;
        g.girlAt[0] = v[THOR_X] + 200.0f * sinf(a - 0.6f);
        g.girlAt[1] = v[THOR_Y];
        g.girlAt[2] = v[THOR_Z] + 200.0f * cosf(a - 0.6f);
        if (still) {
            g.speed = 0.0f;
            g.turn = 0.0f;
            g.at[0] = v[THOR_X] + 150.0f;
            g.at[2] = v[THOR_Z];
            g.girlAt[0] = g.at[0] + 60.0f;
            g.girlAt[2] = g.at[2] + 70.0f;
        }
        thor_ghosts_set(&g, v[THOR_PLAYING] != 0.0f);
    }
    return nothing;
}

/* where the two are, twice a second; read between threads, good enough for a log */
static void *watch(void *nothing)
{
    float v[THOR_VALUES];
    ThorMark marks[THOR_MARKS];
    int i, n, near;

    for (;;) {
        usleep(500000);
        if (ico_host_main_ticks() > 60) {
            thor_live_read(v);
            n = thor_live_marks(marks);
            for (i = near = 0; i < n; i++) { /* until they come they are kept far outside */
                near += marks[i].kind == 4 && marks[i].x > -50000.0f && marks[i].x < 50000.0f;
            }
            fprintf(stderr,
                    "thor: watch %u: stage %.0f, he %.0f %.0f %.0f, she (%.0f) %.0f %.0f %.0f%s, "
                    "%d Shadows, looks %.2f %.2f\n",
                    ico_host_main_ticks(), v[THOR_STAGE], v[THOR_X], v[THOR_Y], v[THOR_Z],
                    v[THOR_GIRL], v[THOR_GIRL_X], v[THOR_GIRL_Y], v[THOR_GIRL_Z],
                    v[THOR_SCENE] != 0.0f ? ", scene" : "", near, v[THOR_FACE_X], v[THOR_FACE_Z]);
        }
    }
    return nothing;
}

__attribute__((constructor)) static void begin(void)
{
    char *how = getenv("ICO_THOR_LOCK");
    pthread_t thread;

    if (getenv("ICO_THOR_GHOST") && pthread_create(&thread, NULL, haunt, NULL) == 0) {
        pthread_detach(thread);
    }
    if (getenv("ICO_THOR_WATCH") && pthread_create(&thread, NULL, watch, NULL) == 0) {
        pthread_detach(thread);
    }
    if (how != NULL && strlen(how) > 5 && pthread_create(&thread, NULL, run, how) == 0) {
        pthread_detach(thread);
    }
}
