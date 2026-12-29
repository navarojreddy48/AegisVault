package android.print;

/** The framework hides these constructors from apps, so tests reach them from the same package. */
public final class PrintTestCallbacks {
  private PrintTestCallbacks() {}

  public static final class Write extends PrintDocumentAdapter.WriteResultCallback {
    public volatile Boolean result;

    @Override public void onWriteFinished(PageRange[] pages) { result = true; }

    @Override public void onWriteFailed(CharSequence error) { result = false; }

    @Override public void onWriteCancelled() { result = false; }
  }

  public static final class Layout extends PrintDocumentAdapter.LayoutResultCallback {
    public volatile PrintDocumentInfo info;

    @Override public void onLayoutFinished(PrintDocumentInfo info, boolean changed) { this.info = info; }
  }
}
