import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;

public class Main {
    static void main(String[] args) {
        // You can use print statements as follows for debugging, they'll be visible when running tests.
        String default200 = "HTTP/1.1 200 OK\r\n\r\n";

        try (ServerSocket serverSocket = new ServerSocket(4221)) {

            // Since the tester restarts your program quite often, setting SO_REUSEADDR
            // ensures that we don't run into 'Address already in use' errors
            serverSocket.setReuseAddress(true);

            Socket accept = serverSocket.accept();
            System.out.println("accepted new connection");
            accept.getOutputStream().write(default200.getBytes());
            accept.close();
        } catch (IOException e) {
            System.out.println("IOException: " + e.getMessage());
        }
    }
}
