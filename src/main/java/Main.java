import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

public class Main {

    static String default200 = "HTTP/1.1 200 OK";
    static String CLRF = "\r\n";
    static String notFound404 = "HTTP/1.1 404 Not Found";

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
        byte[] buffer = new byte[1024];
        InputStream inputStream = clientSocket.getInputStream();
        OutputStream outputStream = clientSocket.getOutputStream();
        int bytesRead = inputStream.read(buffer);
        if (bytesRead <= 0) {
            return;
        }
        String requestPath = getRequestPath(buffer, bytesRead);
        Map<String, String> headers = parseHeaders(buffer, bytesRead);
        handleRequest(outputStream, requestPath, headers, directory);
        outputStream.flush();
    }

    static Map<String, String> parseHeaders(byte[] buffer, int length) {
        String[] lines = getRequestLines(buffer, length);
        Map<String, String> headers = new HashMap<>();
        for (int i = 1; i < lines.length; i++) {
            String[] parts = lines[i].split(": ");
            if (parts.length == 2) {
                headers.put(parts[0], parts[1]);
            }
        }
        return headers;
    }

    static String[] getRequestLines(byte[] buffer, int length) {
        String request = new String(buffer, 0, length, StandardCharsets.ISO_8859_1);
        return request.split(CLRF);
    }

    static void handleRequest(OutputStream outputStream, String requestPath, Map<String, String> requestHeaders, String directory)
            throws IOException {
        if (requestPath.equals("/")) {
            outputStream.write((default200 + CLRF + CLRF).getBytes(StandardCharsets.UTF_8));
        } else if (requestPath.startsWith("/echo")) {
            String[] parts = requestPath.split("/");
            String pathValue = parts.length > 2 ? parts[2] : "";
            if (pathValue.isEmpty()) {
                outputStream.write((notFound404 + CLRF + CLRF).getBytes(StandardCharsets.UTF_8));
                return;
            }
            Map<String, String> headers = Map.of("Content-Type", "text/plain", "Content-Length", String.valueOf(pathValue.length()));
            outputStream.write((default200 + CLRF + attachHeaders(headers) + pathValue).getBytes(StandardCharsets.UTF_8));
        } else if (requestPath.startsWith("/user-agent")) {
            String userAgent = handleUserAgent(requestHeaders);
            Map<String, String> headers = Map.of("Content-Type", "text/plain", "Content-Length", String.valueOf(userAgent.length()));
            outputStream.write((default200 + CLRF + attachHeaders(headers) + userAgent).getBytes(StandardCharsets.UTF_8));
        } else if (requestPath.startsWith("/files/")) {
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
        Path base = Path.of(directory).toAbsolutePath().normalize();
        Path resolved = base.resolve(fileName).normalize();
        if (!resolved.startsWith(base)) {
            throw new FileNotFoundException("Path escapes directory: " + fileName);
        }
        File file = resolved.toFile();
        if (!file.exists() || !file.isFile()) {
            throw new FileNotFoundException("File not found: " + fileName);
        }
        return new FileInputStream(file);
    }

    static String handleUserAgent(Map<String, String> headers) {
        String userAgent = headers.get("User-Agent");
        if (userAgent == null) {
            return "";
        }
        return userAgent;
    }

    static String getRequestMethod(byte[] buffer, int length) {
        String[] lines = getRequestLines(buffer, length);
        if (lines.length == 0) {
            return "";
        }
        String[] parts = lines[0].split(" ");
        return parts.length > 0 ? parts[0] : "";
    }

    static String getRequestPath(byte[] buffer, int length) {
        String[] lines = getRequestLines(buffer, length);
        if (lines.length == 0) {
            return "";
        }
        String[] parts = lines[0].split(" ");
        return parts.length > 1 ? parts[1] : "";
    }

    static String attachHeaders(Map<String, String> headers) {
        StringBuilder sbHeaders = new StringBuilder();
        headers.forEach((key, value) -> sbHeaders.append(key).append(": ").append(value).append("\r\n"));
        sbHeaders.append("\r\n");
        return sbHeaders.toString();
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
