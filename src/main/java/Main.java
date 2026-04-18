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

    static void main(String[] args) {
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
        String response = handleRequest(requestPath, headers, directory);
        outputStream.write(response.getBytes(StandardCharsets.UTF_8));
        outputStream.flush();
    }

//    static FileInputStream getFile(String path) throws IOException {
//        File file  = Path.of(path).toFile();
//        int lenght = file.getPath().getBytes(StandardCharsets.UTF_8).length
//        return new FileInputStream(file);
//    }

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

    static String handleRequest(String requestPath, Map<String, String> requestHeaders, String directory) {
        if (requestPath.equals("/")) {
            return default200 + CLRF + CLRF;
        } else if (requestPath.startsWith("/echo")) {
            String[] parts = requestPath.split("/");
            String pathValue = parts.length > 2 ? parts[2] : "";
            if (pathValue.isEmpty()) {
                return notFound404 + CLRF + CLRF;
            }
            Map<String, String> headers = Map.of("Content-Type", "text/plain", "Content-Length", String.valueOf(pathValue.length()));
            return default200 + CLRF + attachHeaders(headers) + pathValue;
        } else if (requestPath.startsWith("/user-agent")) {
            String userAgent = handleUserAgent(requestHeaders);
            Map<String, String> headers = Map.of("Content-Type", "text/plain", "Content-Length", String.valueOf(userAgent.length()));
            return default200 + CLRF + attachHeaders(headers) + userAgent;
        } else if (requestPath.startsWith("/files/")) {
            String[] parts = requestPath.split("/");
            String fileName = parts.length > 2 ? parts[2] : "";
            if (fileName.isEmpty()) {
                return notFound404 + CLRF + CLRF;
            }
            try {
                FileInputStream fileStream = getFile("/files/" + fileName, directory);
                byte[] fileContent = fileStream.readAllBytes();
                Map<String, String> headers = Map.of("Content-Type", "application/octet-stream", "Content-Length", String.valueOf(fileContent.length));
                return default200 + CLRF + attachHeaders(headers) + new String(fileContent, StandardCharsets.UTF_8);
            } catch (IOException e) {
                return notFound404 + CLRF + CLRF;
            }
        }
        return notFound404 + CLRF + CLRF;
    }

    static FileInputStream getFile(String path, String directory) throws IOException {
        File file = Path.of(directory, path).toFile();
        if (!file.exists() || !file.isFile()) {
            throw new FileNotFoundException("File not found: " + path);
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
