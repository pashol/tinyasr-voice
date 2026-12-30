package dev.tinyasrvoice;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipInputStream;

/** Downloads one file, verifies it and stores it decompressed. */
final class Downloader
{
  interface Progress { void at(int percent); }

  static void fetch(Context ctx, Download f, Progress progress)
      throws IOException, NoSuchAlgorithmException
  {
    File target = f.path(ctx);
    File packed = new File(target.getPath() + ".packed.part");
    File unpacked = new File(target.getPath() + ".part");
    try
    {
      MessageDigest sha = MessageDigest.getInstance("SHA-256");
      HttpURLConnection con =
        (HttpURLConnection)new URL(f.getUrl()).openConnection();
      con.setConnectTimeout(15000);
      con.setReadTimeout(30000);
      if (con.getResponseCode() != 200)
        throw new IOException("HTTP " + con.getResponseCode());
      try (InputStream in = con.getInputStream();
           OutputStream out = new FileOutputStream(packed))
      {
        byte[] buf = new byte[1 << 16];
        long total = 0;
        int last = -1;
        for (int n; (n = in.read(buf)) > 0;)
        {
          sha.update(buf, 0, n);
          out.write(buf, 0, n);
          total += n;
          int percent = (int)(total * 100 / f.getSize());
          if (percent != last)
            progress.at(last = percent);
        }
      }
      finally { con.disconnect(); }
      StringBuilder hex = new StringBuilder();
      for (byte b : sha.digest())
        hex.append(String.format("%02x", b & 0xff));
      if (!hex.toString().equals(f.getSha256()))
        throw new IOException("checksum mismatch");
      try (InputStream in = unpack(f, new FileInputStream(packed));
           OutputStream out = new FileOutputStream(unpacked))
      {
        byte[] buf = new byte[1 << 16];
        for (int n; (n = in.read(buf)) > 0;)
          out.write(buf, 0, n);
      }
      if (!unpacked.renameTo(target))
        throw new IOException("cannot store " + target.getName());
    }
    finally
    {
      packed.delete();
      unpacked.delete();
    }
  }

  private static InputStream unpack(Download f, InputStream in) throws IOException
  {
    if (!f.getName().endsWith(".zip"))
      return new GZIPInputStream(in);
    ZipInputStream zip = new ZipInputStream(in);
    if (zip.getNextEntry() == null)
      throw new IOException("empty archive");
    return zip;
  }
}
