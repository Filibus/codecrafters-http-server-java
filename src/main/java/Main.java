import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

public class Main {

    static String default200 = "HTTP/1.1 200 OK\r\n\r\n";
    static String notFound404 = "HTTP/1.1 404 Not Found\r\n\r\n";

    public static void main(String[] args) {
        // You can use print statements as follows for debugging, they'll be visible when running tests.

        try (ServerSocket serverSocket = new ServerSocket(4221)) {

            // Since the tester restarts your program quite often, setting SO_REUSEADDR
            // ensures that we don't run into 'Address already in use' errors
            serverSocket.setReuseAddress(true);

            try (Socket clientSocket = serverSocket.accept()) {
                byte[] buffer = new byte[1024];
                InputStream inputStream = clientSocket.getInputStream();
                OutputStream outputStream = clientSocket.getOutputStream();
                int bytesRead = inputStream.read(buffer);
                if (bytesRead <= 0) {
                    return;
                }
                String requestPath = getRequestPath(buffer, bytesRead);
                String response = handleRequest(requestPath);
                outputStream.write(response.getBytes(StandardCharsets.UTF_8));
                outputStream.flush();
            }
        } catch (IOException e) {
            System.out.println("IOException: " + e.getMessage());
        }
    }

    static String[] getRequestLines(byte[] buffer, int length) {
        String request = new String(buffer, 0, length, StandardCharsets.ISO_8859_1);
        return request.split("\r\n");
    }

    static String handleRequest(String requestPath) {
        if (requestPath.equals("/")) {
            return default200;
        }
        return notFound404;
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

}
