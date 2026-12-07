package newbank.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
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
		this(ip, port, System.in, System.out, false);
	}

	ExampleClient(String ip, int port, InputStream in, PrintStream out) throws UnknownHostException, IOException {
		this(ip, port, in, out, false);
	}

	private ExampleClient(String ip, int port, InputStream in, PrintStream out, boolean exitProcessOnClose)
			throws UnknownHostException, IOException {
		this.exitProcessOnClose = exitProcessOnClose;
		server = new Socket(ip, port);
		userInput = new BufferedReader(new InputStreamReader(in));
		bankServerOut = new PrintWriter(server.getOutputStream(), true);

		bankServerResponceThread = new Thread(() -> {
			try {
				BufferedReader bankServerIn = new BufferedReader(new InputStreamReader(server.getInputStream()));
				String responce;
				while ((responce = bankServerIn.readLine()) != null) {
					out.println(responce);
				}
			} catch (IOException ignored) {
				// connection closed
			} finally {
				out.flush();
				closeServerSocket();
				if (this.exitProcessOnClose) {
					System.exit(0);
				}
			}
		});
		bankServerResponceThread.start();
	}

	@Override
	public void run() {
		try {
			try {
				String command;
				while (!server.isClosed() && (command = userInput.readLine()) != null) {
					bankServerOut.println(command);
				}
			} catch (IOException ignored) {
				// input closed
			}
			bankServerOut.flush();
			halfCloseOutput();
			waitForServerResponses();
		} finally {
			closeServerSocket();
		}
	}

	private void halfCloseOutput() {
		if (!server.isClosed() && !server.isOutputShutdown()) {
			try {
				server.shutdownOutput();
			} catch (IOException ignored) {
				// socket already closed by server
			}
		}
	}

	private void waitForServerResponses() {
		try {
			bankServerResponceThread.join();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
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
			new ExampleClient("localhost", 14002, System.in, System.out, true).start();
		} catch (IOException e) {
			System.out
					.println("Could not connect to NewBank server on localhost:14002. Please start the server first.");
		}
	}
}
