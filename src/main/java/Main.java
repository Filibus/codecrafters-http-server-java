import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

public class Main {

    static String default200 = "HTTP/1.1 200 OK";
    static String default201 = "HTTP/1.1 201 Created";
    static String CLRF = "\r\n";
    static String notFound404 = "HTTP/1.1 404 Not Found";

    record HttpRequest(String method, String path, Map<String, String> headers, byte[] body) {
    }

    public static void main(String[] args) {
        // You can use print statements as follows for debugging, they'll be visible when running tests.

        try (ServerSocket serverSocket = new ServerSocket(4221)) {

            // Since the tester restarts your program quite often, setting SO_REUSEADDR
            // ensures that we don't run into 'Address already in use' errors
            serverSocket.setReuseAddress(true);

            while (true) {

                Socket clientSocket = serverSocket.accept();
                Thread.ofVirtual().start(() -> {
                    try (clientSocket) {
                        handleClient(clientSocket, getDirectory(args));
                    } catch (IOException e) {
                        System.out.println("IOException: " + e.getMessage());
                    }
                });
            }
        } catch (IOException e) {
            System.out.println("IOException: " + e.getMessage());
        }
    }

    static void handleClient(Socket clientSocket, String directory) throws IOException {
        InputStream inputStream = clientSocket.getInputStream();
        OutputStream outputStream = clientSocket.getOutputStream();
        HttpRequest request = readHttpRequest(inputStream);
        handleRequest(outputStream, request, directory);
        outputStream.flush();
    }

    static HttpRequest readHttpRequest(InputStream in) throws IOException {
        byte[] buf = new byte[8192];
        int total = 0;
        int headerEnd = -1;
        while (headerEnd < 0) {
            if (total >= buf.length) {
                buf = Arrays.copyOf(buf, buf.length * 2);
            }
            int n = in.read(buf, total, buf.length - total);
            if (n <= 0) {
                throw new IOException("Unexpected end of stream while reading headers");
            }
            total += n;
            headerEnd = indexOfHeaderEnd(buf, total);
        }

        int bodyStart = headerEnd + 4;
        String headerSection = new String(buf, 0, headerEnd, StandardCharsets.ISO_8859_1);
        String[] headerLines = headerSection.split(CLRF, -1);
        if (headerLines.length == 0) {
            return new HttpRequest("", "", Map.of(), new byte[0]);
        }

        String[] requestLineParts = headerLines[0].split(" ");
        String method = requestLineParts.length > 0 ? requestLineParts[0] : "";
        String path = requestLineParts.length > 1 ? requestLineParts[1] : "";

        Map<String, String> headers = new HashMap<>();
        for (int i = 1; i < headerLines.length; i++) {
            String line = headerLines[i];
            int colon = line.indexOf(": ");
            if (colon != -1) {
                headers.put(line.substring(0, colon), line.substring(colon + 2));
            }
        }

        int contentLength = 0;
        String cl = headers.get("Content-Length");
        if (cl != null) {
            contentLength = Integer.parseInt(cl.trim());
        }

        byte[] body = new byte[contentLength];
        int alreadyInBuffer = total - bodyStart;
        if (alreadyInBuffer >= contentLength) {
            System.arraycopy(buf, bodyStart, body, 0, contentLength);
        } else {
            System.arraycopy(buf, bodyStart, body, 0, Math.max(0, alreadyInBuffer));
            int read = Math.max(0, alreadyInBuffer);
            while (read < contentLength) {
                int r = in.read(body, read, contentLength - read);
                if (r <= 0) {
                    throw new IOException("Unexpected end of stream while reading body");
                }
                read += r;
            }
        }

        return new HttpRequest(method, path, headers, body);
    }

    static int indexOfHeaderEnd(byte[] buf, int len) {
        for (int i = 0; i + 3 < len; i++) {
            if (buf[i] == '\r' && buf[i + 1] == '\n' && buf[i + 2] == '\r' && buf[i + 3] == '\n') {
                return i;
            }
        }
        return -1;
    }

    static void handleRequest(OutputStream outputStream, HttpRequest request, String directory)
            throws IOException {
        String requestPath = request.path();
        String requestMethod = request.method();
        Map<String, String> requestHeaders = request.headers();

        if (requestPath.equals("/")) {
            outputStream.write((default200 + CLRF + CLRF).getBytes(StandardCharsets.UTF_8));
        } else if (requestPath.startsWith("/echo")) {
            String[] parts = requestPath.split("/");
            String pathValue = parts.length > 2 ? parts[2] : "";
            if (pathValue.isEmpty()) {
                outputStream.write((notFound404 + CLRF + CLRF).getBytes(StandardCharsets.UTF_8));
                return;
            }
            byte[] bodyBytes = pathValue.getBytes(StandardCharsets.UTF_8);
            String acceptEncoding = requestHeaders.get("Accept-Encoding");
            boolean useGzip = acceptEncoding != null && acceptEncoding.contains("gzip");

            Map<String, String> responseHeaders = new HashMap<>();
            responseHeaders.put("Content-Type", "text/plain");
            byte[] responseBodyBytes;
            if (useGzip) {
                responseBodyBytes = gzipCompress(bodyBytes);
                responseHeaders.put("Content-Encoding", "gzip");
            } else {
                responseBodyBytes = bodyBytes;
            }
            responseHeaders.put("Content-Length", String.valueOf(responseBodyBytes.length));

            outputStream.write((default200 + CLRF + attachHeaders(responseHeaders)).getBytes(StandardCharsets.UTF_8));
            outputStream.write(responseBodyBytes);
        } else if (requestPath.startsWith("/user-agent")) {
            String userAgent = handleUserAgent(requestHeaders);
            Map<String, String> headers = Map.of("Content-Type", "text/plain", "Content-Length", String.valueOf(userAgent.length()));
            outputStream.write((default200 + CLRF + attachHeaders(headers) + userAgent).getBytes(StandardCharsets.UTF_8));
        } else if (requestPath.startsWith("/files/")) {
            String[] parts = requestPath.split("/");
            String fileName = parts.length > 2 ? parts[2] : "";
            if ("POST".equals(requestMethod)) {
                if (fileName.isEmpty()) {
                    outputStream.write((notFound404 + CLRF + CLRF).getBytes(StandardCharsets.UTF_8));
                    return;
                }
                writeUploadedFile(directory, fileName, request.body());
                outputStream.write((default201 + CLRF + CLRF).getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (!writeFileResponse(outputStream, requestPath, directory)) {
                outputStream.write((notFound404 + CLRF + CLRF).getBytes(StandardCharsets.UTF_8));
            }
        } else {
            outputStream.write((notFound404 + CLRF + CLRF).getBytes(StandardCharsets.UTF_8));
        }
    }

    static boolean writeFileResponse(OutputStream outputStream, String requestPath, String directory) throws IOException {
        String[] parts = requestPath.split("/");
        String fileName = parts.length > 2 ? parts[2] : "";
        if (fileName.isEmpty()) {
            return false;
        }
        try (FileInputStream fileStream = openFileForServing(directory, fileName)) {
            byte[] fileContent = fileStream.readAllBytes();
            String headerBlock = default200 + CLRF
                    + "Content-Type: application/octet-stream" + CLRF
                    + "Content-Length: " + fileContent.length + CLRF
                    + CLRF;
            outputStream.write(headerBlock.getBytes(StandardCharsets.US_ASCII));
            outputStream.write(fileContent);
            return true;
        } catch (FileNotFoundException e) {
            return false;
        }
    }

    static FileInputStream openFileForServing(String directory, String fileName) throws IOException {
        Path path = resolveUnderDirectory(directory, fileName);
        File file = path.toFile();
        if (!file.exists() || !file.isFile()) {
            throw new FileNotFoundException("File not found: " + fileName);
        }
        return new FileInputStream(file);
    }

    static Path resolveUnderDirectory(String directory, String fileName) throws FileNotFoundException {
        Path base = Path.of(directory).toAbsolutePath().normalize();
        Path resolved = base.resolve(fileName).normalize();
        if (!resolved.startsWith(base)) {
            throw new FileNotFoundException("Path escapes directory: " + fileName);
        }
        return resolved;
    }

    static void writeUploadedFile(String directory, String fileName, byte[] body) throws IOException {
        Path path = resolveUnderDirectory(directory, fileName);
        Files.write(path, body);
    }

    static String handleUserAgent(Map<String, String> headers) {
        String userAgent = headers.get("User-Agent");
        if (userAgent == null) {
            return "";
        }
        return userAgent;
    }

    static String attachHeaders(Map<String, String> headers) {
        StringBuilder sbHeaders = new StringBuilder();
        headers.forEach((key, value) -> sbHeaders.append(key).append(": ").append(value).append("\r\n"));
        sbHeaders.append("\r\n");
        return sbHeaders.toString();
    }

    static byte[] gzipCompress(byte[] data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(data);
        }
        return out.toByteArray();
    }

    static String getDirectory(String[] args) {
        String directory = "";
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--directory")) {
                if (i < args.length - 1) {
                    directory = args[i + 1];
                }
            }
        }
        return directory;
    }

}
