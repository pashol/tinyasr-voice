package dev.tinyasrvoice;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import java.util.ArrayList;
import java.util.List;

/** Records 16 kHz mono float audio until stopped. Long recordings are handed
    out in segments, so that there is no limit on their length. */
final class Recorder
{
  /** The latest samples and their loudness (RMS), on the recording thread. */
  interface Chunk { void at(float[] pcm, float rms); }
  /** A finished segment, on the recording thread. */
  interface Segment { void done(float[] pcm); }

  static final int RATE = 16000;
  /** A segment ends at the first pause after this length, */
  private static final int CUT_AT_PAUSE = RATE * 20;
  /** or here if there is none. */
  private static final int CUT_ALWAYS = RATE * 30;
  private static final float QUIET = 0.01f;

  private final AudioRecord _record;
  private final List<float[]> _chunks = new ArrayList<float[]>();
  private final Thread _thread;
  private volatile boolean _running = true;
  private int _length = 0;

  /** Requires the RECORD_AUDIO permission. */
  @SuppressWarnings("MissingPermission")
  Recorder(Chunk listener, Segment segment)
  {
    int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_FLOAT);
    _record = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT,
        Math.max(min, RATE * 4));
    if (_record.getState() != AudioRecord.STATE_INITIALIZED)
    {
      _record.release();
      throw new IllegalStateException("microphone unavailable");
    }
    _record.startRecording();
    _thread = new Thread(() -> {
      float[] buf = new float[RATE / 30];
      while (_running)
      {
        int n = _record.read(buf, 0, buf.length, AudioRecord.READ_BLOCKING);
        if (n <= 0)
          break;
        float[] chunk = new float[n];
        System.arraycopy(buf, 0, chunk, 0, n);
        _chunks.add(chunk);
        _length += n;
        double sum = 0;
        for (float v : chunk)
          sum += v * v;
        float rms = (float)Math.sqrt(sum / n);
        listener.at(chunk, rms);
        if (_length >= CUT_ALWAYS || (_length >= CUT_AT_PAUSE && rms < QUIET))
          segment.done(take());
      }
    });
    _thread.start();
  }

  private float[] take()
  {
    float[] pcm = new float[_length];
    int at = 0;
    for (float[] c : _chunks)
    {
      System.arraycopy(c, 0, pcm, at, c.length);
      at += c.length;
    }
    _chunks.clear();
    _length = 0;
    return pcm;
  }

  /** Returns what was not yet handed out. All segments are delivered before
      this returns. */
  float[] stop()
  {
    _running = false;
    try { _thread.join(); }
    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    _record.stop();
    _record.release();
    return take();
  }
}
