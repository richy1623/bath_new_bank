package newbank.client;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ExampleClientTest {

	@Test
	void pipedInputEndingBeforeDelayedServerReplyStillPrintsFinalResponses() throws Exception {
		List<String> receivedByServer = new ArrayList<>();

		try (ServerSocket serverSocket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			Thread serverThread = new Thread(() -> {
				try (Socket accepted = serverSocket.accept();
						BufferedReader in = new BufferedReader(
								new InputStreamReader(accepted.getInputStream(), StandardCharsets.UTF_8));
						PrintWriter out = new PrintWriter(accepted.getOutputStream(), true)) {
					out.println("=== Welcome to NewBank ===");
					String line;
					while ((line = in.readLine()) != null) {
						receivedByServer.add(line);
					}
					// Simulate server work (e.g. Argon2 login + command dispatch) completing after
					// the client's piped stdin has already reached EOF.
					Thread.sleep(75);
					out.println("Savings: 1000.0");
					out.println("Goodbye!");
				} catch (IOException | InterruptedException ignored) {
					Thread.currentThread().interrupt();
				}
			});
			serverThread.start();

			byte[] pipedBytes = "1\nBhagy\n\n1\n11\n".getBytes(StandardCharsets.UTF_8);
			ByteArrayOutputStream captured = new ByteArrayOutputStream();
			PrintStream outStream = new PrintStream(captured, true, StandardCharsets.UTF_8);

			ExampleClient client = new ExampleClient("127.0.0.1", serverSocket.getLocalPort(),
					new ByteArrayInputStream(pipedBytes), outStream);
			client.start();
			client.join(5000);
			serverThread.join(5000);

			String output = captured.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
			assertTrue(receivedByServer.contains("11"));
			assertTrue(output.contains("=== Welcome to NewBank ==="));
			assertTrue(output.contains("Savings: 1000.0\nGoodbye!\n"));
		}
	}
}
