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

    record HttpRequest(String method, String path, String httpVersion, Map<String, String> headers, byte[] body) {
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
        while (true) {
            HttpRequest request = readHttpRequest(inputStream);
            if (request == null) {
                break;
            }
            boolean closeAfter = shouldCloseAfterResponse(request);
            handleRequest(outputStream, request, directory, closeAfter);
            outputStream.flush();
            if (closeAfter) {
                break;
            }
        }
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
                if (total == 0) {
                    return null;
                }
                throw new IOException("Unexpected end of stream while reading headers");
            }
            total += n;
            headerEnd = indexOfHeaderEnd(buf, total);
        }

        int bodyStart = headerEnd + 4;
        String headerSection = new String(buf, 0, headerEnd, StandardCharsets.ISO_8859_1);
        String[] headerLines = headerSection.split(CLRF, -1);
        if (headerLines.length == 0) {
            return new HttpRequest("", "", "HTTP/1.1", Map.of(), new byte[0]);
        }

        String[] requestLineParts = headerLines[0].split(" ");
        String method = requestLineParts.length > 0 ? requestLineParts[0] : "";
        String path = requestLineParts.length > 1 ? requestLineParts[1] : "";
        String httpVersion = requestLineParts.length > 2 ? requestLineParts[2] : "HTTP/1.1";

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

        return new HttpRequest(method, path, httpVersion, headers, body);
    }

    static String getHeaderIgnoreCase(Map<String, String> headers, String name) {
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    static boolean connectionTokensContain(String connectionHeader, String token) {
        if (connectionHeader == null) {
            return false;
        }
        for (String part : connectionHeader.split(",")) {
            if (part.trim().equalsIgnoreCase(token)) {
                return true;
            }
        }
        return false;
    }

    static boolean shouldCloseAfterResponse(HttpRequest request) {
        String version = request.httpVersion().isEmpty() ? "HTTP/1.1" : request.httpVersion();
        String connection = getHeaderIgnoreCase(request.headers(), "Connection");
        if (connectionTokensContain(connection, "close")) {
            return true;
        }
        if (version.equalsIgnoreCase("HTTP/1.0")) {
            return !connectionTokensContain(connection, "keep-alive");
        }
        return false;
    }

    static String buildHeaderBlock(String statusLine, Map<String, String> headers, boolean closeAfter, String requestHttpVersion) {
        StringBuilder sb = new StringBuilder();
        sb.append(statusLine).append(CLRF);
        if (closeAfter) {
            sb.append("Connection: close").append(CLRF);
        } else if ("HTTP/1.0".equalsIgnoreCase(requestHttpVersion)) {
            sb.append("Connection: keep-alive").append(CLRF);
        }
        headers.forEach((key, value) -> sb.append(key).append(": ").append(value).append(CLRF));
        sb.append(CLRF);
        return sb.toString();
    }

    static int indexOfHeaderEnd(byte[] buf, int len) {
        for (int i = 0; i + 3 < len; i++) {
            if (buf[i] == '\r' && buf[i + 1] == '\n' && buf[i + 2] == '\r' && buf[i + 3] == '\n') {
                return i;
            }
        }
        return -1;
    }

    static void handleRequest(OutputStream outputStream, HttpRequest request, String directory, boolean closeAfter)
            throws IOException {
        String requestPath = request.path();
        String requestMethod = request.method();
        Map<String, String> requestHeaders = request.headers();
        String httpVersion = request.httpVersion();

        if (requestPath.equals("/")) {
            outputStream.write(buildHeaderBlock(default200, Map.of(), closeAfter, httpVersion).getBytes(StandardCharsets.UTF_8));
        } else if (requestPath.startsWith("/echo")) {
            String[] parts = requestPath.split("/");
            String pathValue = parts.length > 2 ? parts[2] : "";
            if (pathValue.isEmpty()) {
                outputStream.write(buildHeaderBlock(notFound404, Map.of(), closeAfter, httpVersion).getBytes(StandardCharsets.UTF_8));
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

            outputStream.write(buildHeaderBlock(default200, responseHeaders, closeAfter, httpVersion).getBytes(StandardCharsets.UTF_8));
            outputStream.write(responseBodyBytes);
        } else if (requestPath.startsWith("/user-agent")) {
            String userAgent = handleUserAgent(requestHeaders);
            byte[] userAgentBytes = userAgent.getBytes(StandardCharsets.UTF_8);
            Map<String, String> headers = new HashMap<>();
            headers.put("Content-Type", "text/plain");
            headers.put("Content-Length", String.valueOf(userAgentBytes.length));
            outputStream.write(buildHeaderBlock(default200, headers, closeAfter, httpVersion).getBytes(StandardCharsets.UTF_8));
            outputStream.write(userAgentBytes);
        } else if (requestPath.startsWith("/files/")) {
            String[] parts = requestPath.split("/");
            String fileName = parts.length > 2 ? parts[2] : "";
            if ("POST".equals(requestMethod)) {
                if (fileName.isEmpty()) {
                    outputStream.write(buildHeaderBlock(notFound404, Map.of(), closeAfter, httpVersion).getBytes(StandardCharsets.UTF_8));
                    return;
                }
                writeUploadedFile(directory, fileName, request.body());
                outputStream.write(buildHeaderBlock(default201, Map.of(), closeAfter, httpVersion).getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (!writeFileResponse(outputStream, requestPath, directory, closeAfter, httpVersion)) {
                outputStream.write(buildHeaderBlock(notFound404, Map.of(), closeAfter, httpVersion).getBytes(StandardCharsets.UTF_8));
            }
        } else {
            outputStream.write(buildHeaderBlock(notFound404, Map.of(), closeAfter, httpVersion).getBytes(StandardCharsets.UTF_8));
        }
    }

    static boolean writeFileResponse(OutputStream outputStream, String requestPath, String directory, boolean closeAfter,
                                       String requestHttpVersion) throws IOException {
        String[] parts = requestPath.split("/");
        String fileName = parts.length > 2 ? parts[2] : "";
        if (fileName.isEmpty()) {
            return false;
        }
        try (FileInputStream fileStream = openFileForServing(directory, fileName)) {
            byte[] fileContent = fileStream.readAllBytes();
            Map<String, String> headers = new HashMap<>();
            headers.put("Content-Type", "application/octet-stream");
            headers.put("Content-Length", String.valueOf(fileContent.length));
            outputStream.write(buildHeaderBlock(default200, headers, closeAfter, requestHttpVersion).getBytes(StandardCharsets.US_ASCII));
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
