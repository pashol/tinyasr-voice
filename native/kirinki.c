#include <jni.h>
#include <string.h>
#include "kirinki.h"

#define FN(ret, name) JNIEXPORT ret JNICALL Java_dev_tinyasrvoice_Kirinki_##name

static void fail(JNIEnv *env)
{
  (*env)->ThrowNew(env, (*env)->FindClass(env, "java/lang/IllegalStateException"),
      kirinki_last_error());
}

FN(jlong, load)(JNIEnv *env, jclass c, jstring path)
{
  kirinki_global_t *m = NULL;
  kirinki_config_t config = kirinki_config_default();
  const char *p = (*env)->GetStringUTFChars(env, path, NULL);
  kirinki_status_t status = kirinki_global_open(p, &config, &m);
  (*env)->ReleaseStringUTFChars(env, path, p);
  if (status != KIRINKI_OK)
    fail(env);
  return (jlong)(intptr_t)m;
}

FN(void, free)(JNIEnv *env, jclass c, jlong m)
{
  kirinki_global_destroy((kirinki_global_t *)(intptr_t)m);
}

/* UTF-8 bytes rather than a jstring because NewStringUTF rejects characters
   outside the BMP. */
FN(jbyteArray, transcribe)(JNIEnv *env, jclass c, jlong m, jfloatArray pcm, jstring lang)
{
  kirinki_global_options_t options = kirinki_global_options_default();
  const char *l = (*env)->GetStringUTFChars(env, lang, NULL);
  options.language = kirinki_language_from_code(l);
  (*env)->ReleaseStringUTFChars(env, lang, l);
  kirinki_result_t result;
  memset(&result, 0, sizeof result);
  jsize n = (*env)->GetArrayLength(env, pcm);
  jfloat *s = (*env)->GetFloatArrayElements(env, pcm, NULL);
  kirinki_status_t status = kirinki_global_transcribe_f32(
      (kirinki_global_t *)(intptr_t)m, s, n, &options, &result);
  (*env)->ReleaseFloatArrayElements(env, pcm, s, JNI_ABORT);
  if (status != KIRINKI_OK)
  {
    fail(env);
    return NULL;
  }
  jsize len = result.text == NULL ? 0 : strlen(result.text);
  jbyteArray out = (*env)->NewByteArray(env, len);
  if (out != NULL && len > 0)
    (*env)->SetByteArrayRegion(env, out, 0, len, (const jbyte *)result.text);
  kirinki_result_free(&result);
  return out;
}
