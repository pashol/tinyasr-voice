package dev.tinyasrvoice;

/** JNI bridge to TinyASR, see native/jni.c. */
final class Engine
{
  static { System.loadLibrary("voice"); }

  static native long load(String asrPath, String vadPath);
  static native void free(long models);
  static native long loadLid(byte[] model, byte[] vad);
  static native void freeLid(long lid);
  static native String detect(long lid, float[] pcm, String candidates);
  static native byte[] transcribe(long models, float[] pcm, String lang);
}
