package android.print;

import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;

import java.io.File;

/**
 * Writes a WebView's print output straight to a PDF file, without the system print dialog.
 * It lives in the android.print package because the layout/write callbacks have no public
 * constructor outside it. This is a widely used approach for on-device HTML → PDF.
 */
public final class PdfPrint {

    public interface Callback {
        void onDone();
        void onFailed(String message);
    }

    private PdfPrint() {}

    public static void write(final PrintDocumentAdapter adapter, PrintAttributes attributes, final File out, final Callback cb) {
        adapter.onStart();
        adapter.onLayout(null, attributes, null, new PrintDocumentAdapter.LayoutResultCallback() {
            @Override
            public void onLayoutFinished(PrintDocumentInfo info, boolean changed) {
                final ParcelFileDescriptor pfd;
                try {
                    pfd = ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_CREATE
                            | ParcelFileDescriptor.MODE_TRUNCATE | ParcelFileDescriptor.MODE_READ_WRITE);
                } catch (Exception e) {
                    cb.onFailed(String.valueOf(e.getMessage()));
                    return;
                }
                adapter.onWrite(new PageRange[]{PageRange.ALL_PAGES}, pfd, new CancellationSignal(),
                        new PrintDocumentAdapter.WriteResultCallback() {
                            @Override
                            public void onWriteFinished(PageRange[] pages) {
                                try { pfd.close(); } catch (Exception ignored) { }
                                adapter.onFinish();
                                cb.onDone();
                            }

                            @Override
                            public void onWriteFailed(CharSequence error) {
                                try { pfd.close(); } catch (Exception ignored) { }
                                adapter.onFinish();
                                cb.onFailed(String.valueOf(error));
                            }

                            @Override
                            public void onWriteCancelled() {
                                try { pfd.close(); } catch (Exception ignored) { }
                                adapter.onFinish();
                                cb.onFailed("cancelled");
                            }
                        });
            }

            @Override
            public void onLayoutFailed(CharSequence error) {
                adapter.onFinish();
                cb.onFailed(String.valueOf(error));
            }

            @Override
            public void onLayoutCancelled() {
                adapter.onFinish();
                cb.onFailed("cancelled");
            }
        }, null);
    }
}
