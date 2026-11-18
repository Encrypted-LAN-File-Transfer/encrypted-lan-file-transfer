import java.io.IOException;
import java.net.ServerSocket;

public class ServerSocketExperiment {

    public static void main(String[] args) {

        try (ServerSocket serverSocket = new ServerSocket(0)) {

            System.out.println("Server created!");
            System.out.println("Local port: "
                    + serverSocket.getLocalPort());

            System.out.println("Local address: "
                    + serverSocket.getInetAddress());

            System.out.println("Bound: "
                    + serverSocket.isBound());

            System.out.println("Closed: "
                    + serverSocket.isClosed());

        } catch (IOException e) {
            e.printStackTrace();
        }

    }
}