package android.graphics;
public class Bitmap {
  public enum CompressFormat { JPEG, PNG }
  public int getWidth() { return 0; } public int getHeight() { return 0; }
  public void getPixels(int[] p, int o, int s, int x, int y, int w, int h) { }
  public void recycle() { }
  public static Bitmap createScaledBitmap(Bitmap b, int w, int h, boolean f) { return b; }
  public boolean compress(CompressFormat f, int q, java.io.OutputStream o) { return true; }
}
