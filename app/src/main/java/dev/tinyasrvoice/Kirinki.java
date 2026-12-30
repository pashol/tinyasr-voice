package dev.tinyasrvoice;

/** JNI bridge to Kirinki-Global, see native/kirinki.c. */
final class Kirinki
{
  static { System.loadLibrary("kirinki"); }

  static native long load(String path);
  static native void free(long model);
  /** [lang] is an ISO 639-1 code, or "" to let the model decide. */
  static native byte[] transcribe(long model, float[] pcm, String lang);
}
