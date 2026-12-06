package newbank.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.Socket;
import java.net.UnknownHostException;

public class ExampleClient extends Thread {

	private final Socket server;
	private final PrintWriter bankServerOut;
	private final BufferedReader userInput;
	private final Thread bankServerResponceThread;
	private final boolean exitProcessOnClose;

	public ExampleClient(String ip, int port) throws UnknownHostException, IOException {
		this(ip, port, false);
	}

	private ExampleClient(String ip, int port, boolean exitProcessOnClose) throws UnknownHostException, IOException {
		this.exitProcessOnClose = exitProcessOnClose;
		server = new Socket(ip, port);
		userInput = new BufferedReader(new InputStreamReader(System.in));
		bankServerOut = new PrintWriter(server.getOutputStream(), true);

		bankServerResponceThread = new Thread(() -> {
			try (BufferedReader bankServerIn = new BufferedReader(new InputStreamReader(server.getInputStream()))) {
				String responce;
				while ((responce = bankServerIn.readLine()) != null) {
					System.out.println(responce);
				}
			} catch (IOException ignored) {
				// connection closed
			} finally {
				closeServerSocket();
				if (this.exitProcessOnClose) {
					System.exit(0);
				}
			}
		});
		bankServerResponceThread.setDaemon(true);
		bankServerResponceThread.start();
	}

	@Override
	public void run() {
		try {
			String command;
			while (!server.isClosed() && (command = userInput.readLine()) != null) {
				bankServerOut.println(command);
			}
		} catch (IOException ignored) {
			// input closed
		} finally {
			closeServerSocket();
		}
	}

	private void closeServerSocket() {
		try {
			server.close();
		} catch (IOException ignored) {
		}
	}

	public static void main(String[] args) {
		try {
			new ExampleClient("localhost", 14002, true).start();
		} catch (IOException e) {
			System.out
					.println("Could not connect to NewBank server on localhost:14002. Please start the server first.");
		}
	}
}
