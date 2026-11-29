package dev.nnwreplace;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;

import javax.net.ssl.HttpsURLConnection;

final class SampleImage {
    static InputStream open(String address, long expectedSize) throws IOException {
        URL url = new URL(address);
        for (int redirects = 0; redirects <= 5; redirects++) {
            String host = url.getHost();
            if (!"https".equals(url.getProtocol()) || url.getUserInfo() != null
                    || !("downloads.sourceforge.net".equals(host)
                    || host.endsWith(".dl.sourceforge.net"))) {
                throw new IOException("The sample mirror did not provide a SourceForge HTTPS download.");
            }

            var connection = (HttpsURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("Accept-Encoding", "identity");
            boolean streaming = false;
            try {
                int response = connection.getResponseCode();
                if (response == 301 || response == 302 || response == 303
                        || response == 307 || response == 308) {
                    String destination = connection.getHeaderField("Location");
                    if (destination == null) throw new IOException("The sample mirror returned an empty redirect.");
                    url = new URL(url, destination);
                    continue;
                }
                if (response != 200) {
                    throw new IOException("The sample mirror returned HTTP " + response + ".");
                }
                long length = connection.getContentLengthLong();
                if (length >= 0 && length != expectedSize) {
                    throw new IOException("The sample mirror returned an unexpected file size.");
                }

                var stream = new FilterInputStream(connection.getInputStream()) {
                    @Override
                    public void close() throws IOException {
                        try {
                            super.close();
                        } finally {
                            connection.disconnect();
                        }
                    }
                };
                streaming = true;
                return stream;
            } finally {
                if (!streaming) connection.disconnect();
            }
        }
        throw new IOException("The sample mirror redirected too many times.");
    }
}
