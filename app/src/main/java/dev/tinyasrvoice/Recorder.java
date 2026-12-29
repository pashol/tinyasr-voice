package dev.tinyasrvoice;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import java.util.ArrayList;
import java.util.List;

/** Records 16 kHz mono float audio until stopped or full. */
final class Recorder
{
  /** Loudness (RMS) of the latest samples, on the recording thread. */
  interface Level { void at(float rms); }

  static final int RATE = 16000;
  static final int MAX_SECONDS = 120;

  private final AudioRecord _record;
  private final List<float[]> _chunks = new ArrayList<float[]>();
  private final Thread _thread;
  private volatile boolean _running = true;
  private int _length = 0;

  /** Requires the RECORD_AUDIO permission. [full] runs on the recording
      thread when the limit is reached. */
  @SuppressWarnings("MissingPermission")
  Recorder(Level level, Runnable full)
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
        level.at((float)Math.sqrt(sum / n));
        if (_length >= RATE * MAX_SECONDS)
        {
          full.run();
          break;
        }
      }
    });
    _thread.start();
  }

  float[] stop()
  {
    _running = false;
    try { _thread.join(); }
    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    _record.stop();
    _record.release();
    float[] pcm = new float[_length];
    int at = 0;
    for (float[] c : _chunks)
    {
      System.arraycopy(c, 0, pcm, at, c.length);
      at += c.length;
    }
    return pcm;
  }
}
