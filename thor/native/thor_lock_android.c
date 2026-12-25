/* thor/native/thor_lock_android.c: thor_lock.c's way to Java (ThorTogether.java), which carries the messages. */
#include <jni.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "thor_lock.h"

typedef struct Message {
    struct Message *next;
    size_t size;
    unsigned char data[];
} Message;

static pthread_mutex_t s_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t s_some = PTHREAD_COND_INITIALIZER;
static Message *s_first, **s_last = &s_first;

static void out(const void *message, size_t size)
{
    Message *m = malloc(sizeof *m + size);

    if (m == NULL) {
        return;
    }
    m->next = NULL;
    m->size = size;
    memcpy(m->data, message, size);
    pthread_mutex_lock(&s_lock);
    *s_last = m;
    s_last = &m->next;
    pthread_cond_signal(&s_some);
    pthread_mutex_unlock(&s_lock);
}

static Message *first(void)
{
    Message *m = s_first;

    if (m != NULL && (s_first = m->next) == NULL) {
        s_last = &s_first;
    }
    return m;
}

#define THOR_JNI(type, name) JNIEXPORT type JNICALL Java_io_github_sirtobygirl_ico_ThorNative_##name

THOR_JNI(void, togetherBegin)(JNIEnv *env, jclass cls, jboolean host, jint delay)
{
    Message *m;

    (void)env;
    (void)cls;
    pthread_mutex_lock(&s_lock);
    while ((m = first()) != NULL) {
        free(m);
    }
    pthread_mutex_unlock(&s_lock);
    thor_lock_begin(host, delay, out);
}

THOR_JNI(void, togetherEnd)(JNIEnv *env, jclass cls)
{
    (void)env;
    (void)cls;
    thor_lock_end();
}

/* the next message for the other device from into[1] on; its size, 0 when none came in time */
THOR_JNI(jint, togetherNext)(JNIEnv *env, jclass cls, jbyteArray into, jint wait_ms)
{
    struct timespec until;
    Message *m;
    jint size = 0;

    (void)cls;
    clock_gettime(CLOCK_REALTIME, &until);
    until.tv_sec += wait_ms / 1000;
    until.tv_nsec += wait_ms % 1000 * 1000000L;
    if (until.tv_nsec >= 1000000000L) {
        until.tv_nsec -= 1000000000L;
        until.tv_sec++;
    }
    pthread_mutex_lock(&s_lock);
    while ((m = first()) == NULL && pthread_cond_timedwait(&s_some, &s_lock, &until) == 0) {}
    pthread_mutex_unlock(&s_lock);
    if (m != NULL) {
        if ((*env)->GetArrayLength(env, into) > (jsize)m->size) {
            size = (jint)m->size;
            (*env)->SetByteArrayRegion(env, into, 1, size, (const jbyte *)m->data);
        }
        free(m);
    }
    return size;
}

/* a message from the other device, from message[1] on */
THOR_JNI(void, togetherTake)(JNIEnv *env, jclass cls, jbyteArray message, jint size)
{
    unsigned char bytes[THOR_LOCK_MESSAGE];

    (void)cls;
    if (size > 0 && size <= THOR_LOCK_MESSAGE && (*env)->GetArrayLength(env, message) > size) {
        (*env)->GetByteArrayRegion(env, message, 1, size, (jbyte *)bytes);
        thor_lock_take(bytes, (size_t)size);
    }
}

/* the step, waiting, percent, waits, apart; the answer: why the last one ended */
THOR_JNI(jstring, togetherStatus)(JNIEnv *env, jclass cls, jintArray into)
{
    ThorLockStatus now;
    jint v[5];

    (void)cls;
    thor_lock_status(&now);
    v[0] = now.step;
    v[1] = now.waiting;
    v[2] = now.percent;
    v[3] = (jint)now.waits;
    v[4] = (jint)now.apart;
    (*env)->SetIntArrayRegion(env, into, 0, 5, v);
    return (*env)->NewStringUTF(env, now.trouble);
}
