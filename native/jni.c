#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "tinyasr.h"
#include "tinylid.h"

#define FN(ret, name) JNIEXPORT ret JNICALL Java_dev_tinyasrvoice_Engine_##name

static void fail(JNIEnv *env, const char *msg)
{
  (*env)->ThrowNew(env, (*env)->FindClass(env, "java/lang/IllegalStateException"), msg);
}

FN(jlong, load)(JNIEnv *env, jclass c, jstring asr, jstring vad)
{
  char err[512] = "";
  const char *a = (*env)->GetStringUTFChars(env, asr, NULL);
  const char *v = (*env)->GetStringUTFChars(env, vad, NULL);
  tinyasr_models *m = tinyasr_load_file(a, v, err, sizeof err);
  (*env)->ReleaseStringUTFChars(env, asr, a);
  (*env)->ReleaseStringUTFChars(env, vad, v);
  if (m == NULL)
    fail(env, err);
  return (jlong)(intptr_t)m;
}

FN(void, free)(JNIEnv *env, jclass c, jlong m)
{
  tinyasr_free((tinyasr_models *)(intptr_t)m);
}

FN(jlong, loadLid)(JNIEnv *env, jclass c, jbyteArray model, jbyteArray vad)
{
  jsize ml = (*env)->GetArrayLength(env, model), vl = (*env)->GetArrayLength(env, vad);
  jbyte *mb = (*env)->GetByteArrayElements(env, model, NULL);
  jbyte *vb = (*env)->GetByteArrayElements(env, vad, NULL);
  TinylidModel *lid = tinylid_load((const uint8_t *)mb, ml);
  if (lid != NULL && tinylid_set_vad(lid, (const uint8_t *)vb, vl) != 0)
  {
    tinylid_free(lid);
    lid = NULL;
  }
  (*env)->ReleaseByteArrayElements(env, model, mb, JNI_ABORT);
  (*env)->ReleaseByteArrayElements(env, vad, vb, JNI_ABORT);
  if (lid == NULL)
    fail(env, "cannot load the language detection model");
  return (jlong)(intptr_t)lid;
}

FN(void, freeLid)(JNIEnv *env, jclass c, jlong lid)
{
  tinylid_free((TinylidModel *)(intptr_t)lid);
}

/* Returns "de", "en", ... or null when there is no speech. */
FN(jstring, detect)(JNIEnv *env, jclass c, jlong lid, jfloatArray pcm, jstring candidates)
{
  char lang[32] = "";
  float p = 0;
  jsize n = (*env)->GetArrayLength(env, pcm);
  jfloat *s = (*env)->GetFloatArrayElements(env, pcm, NULL);
  const char *cand = (*env)->GetStringUTFChars(env, candidates, NULL);
  int r = tinylid_detect((const TinylidModel *)(intptr_t)lid, s, n, cand, lang, sizeof lang, &p);
  (*env)->ReleaseStringUTFChars(env, candidates, cand);
  (*env)->ReleaseFloatArrayElements(env, pcm, s, JNI_ABORT);
  return r == 1 ? (*env)->NewStringUTF(env, lang) : NULL;
}

/* Whether anything was said, without identifying the language. */
FN(jboolean, hasSpeech)(JNIEnv *env, jclass c, jlong lid, jfloatArray pcm)
{
  jsize n = (*env)->GetArrayLength(env, pcm);
  if (n == 0)
    return JNI_FALSE;
  float *speech = malloc(n * sizeof *speech);
  if (speech == NULL)
  {
    fail(env, "out of memory");
    return JNI_FALSE;
  }
  jfloat *s = (*env)->GetFloatArrayElements(env, pcm, NULL);
  int64_t found = tinylid_speech((const TinylidModel *)(intptr_t)lid, s, n, speech);
  (*env)->ReleaseFloatArrayElements(env, pcm, s, JNI_ABORT);
  free(speech);
  if (found < 0)
    fail(env, "cannot detect speech");
  return found > 0;
}

static double monotonic(void)
{
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return t.tv_sec + t.tv_nsec / 1e9;
}

/* Live recognition. The session must be freed before its models. */
FN(jlong, sessionNew)(JNIEnv *env, jclass c, jlong m, jstring lang)
{
  char err[512] = "";
  const char *l = (*env)->GetStringUTFChars(env, lang, NULL);
  tinyasr_session *s = tinyasr_session_new((tinyasr_models *)(intptr_t)m, l,
      monotonic, 0, 0, err, sizeof err);
  (*env)->ReleaseStringUTFChars(env, lang, l);
  if (s == NULL)
    fail(env, err);
  return (jlong)(intptr_t)s;
}

/* Returns the JSON array of events as UTF-8 bytes. */
FN(jbyteArray, sessionPush)(JNIEnv *env, jclass c, jlong session, jfloatArray pcm)
{
  jsize n = (*env)->GetArrayLength(env, pcm);
  jfloat *s = (*env)->GetFloatArrayElements(env, pcm, NULL);
  const char *events = tinyasr_session_push((tinyasr_session *)(intptr_t)session, s, n);
  (*env)->ReleaseFloatArrayElements(env, pcm, s, JNI_ABORT);
  jsize len = events == NULL ? 0 : strlen(events);
  jbyteArray out = (*env)->NewByteArray(env, len);
  if (out != NULL && len > 0)
    (*env)->SetByteArrayRegion(env, out, 0, len, (const jbyte *)events);
  return out;
}

FN(void, sessionFree)(JNIEnv *env, jclass c, jlong session)
{
  tinyasr_session_free((tinyasr_session *)(intptr_t)session);
}

/* Appends one JSON array of pieces, returned as UTF-8 bytes joined by '\n'. */
static int append(char **buf, size_t *len, const char *piece)
{
  size_t l = strlen(piece);
  char *grown = realloc(*buf, *len + l + 1);
  if (grown == NULL)
    return 0;
  memcpy(grown + *len, piece, l);
  grown[*len + l] = '\n';
  *buf = grown;
  *len += l + 1;
  return 1;
}

/* One JSON array of {"text","start","end"} per line. Bytes rather than a
   jstring because NewStringUTF rejects characters outside the BMP. */
FN(jbyteArray, transcribe)(JNIEnv *env, jclass c, jlong m, jfloatArray pcm, jstring lang)
{
  char err[512] = "";
  const char *l = (*env)->GetStringUTFChars(env, lang, NULL);
  tinyasr_file *f = tinyasr_file_new((tinyasr_models *)(intptr_t)m, l, 0, err, sizeof err);
  (*env)->ReleaseStringUTFChars(env, lang, l);
  if (f == NULL)
  {
    fail(env, err);
    return NULL;
  }
  jsize n = (*env)->GetArrayLength(env, pcm);
  jfloat *s = (*env)->GetFloatArrayElements(env, pcm, NULL);
  tinyasr_file_push(f, s, n);
  (*env)->ReleaseFloatArrayElements(env, pcm, s, JNI_ABORT);
  tinyasr_file_finish(f);
  char *buf = NULL;
  size_t len = 0;
  const char *piece;
  while ((piece = tinyasr_file_next(f)) != NULL)
    if (!append(&buf, &len, piece))
      break;
  tinyasr_file_free(f);
  jbyteArray out = (*env)->NewByteArray(env, len);
  if (out != NULL && len > 0)
    (*env)->SetByteArrayRegion(env, out, 0, len, (const jbyte *)buf);
  free(buf);
  return out;
}
