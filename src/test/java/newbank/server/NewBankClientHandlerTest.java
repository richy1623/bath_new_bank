package newbank.server;

import static org.junit.jupiter.api.Assertions.*;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NewBankClientHandlerTest {

	@TempDir
	Path dir;

	private NewBank bank;

	@BeforeEach
	void setUp() {
		bank = new NewBank(dir.resolve("customers.txt").toString());
	}

	// what the client sees, one reply per line; the input ends after the last line
	private String session(String... typed) {
		String input = typed.length == 0 ? "" : String.join("\n", typed) + "\n";
		return session(new StringReader(input));
	}

	private String session(Reader input) {
		StringWriter shown = new StringWriter();
		new NewBankClientHandler(bank, new BufferedReader(input), new PrintWriter(shown, true)).run();
		return shown.toString().replace("\r\n", "\n");
	}

	private static String lines(String... lines) {
		return String.join("\n", lines) + "\n";
	}

	// ---- logging in, using the bank, logging out ----

	@Test
	void customerLogsInUsesTheBankAndLogsOut() {
		assertEquals(
				lines("Enter Username", "Enter Password", "Checking Details...",
						"Log In Successful. What do you want to do?", "Cheque: 250.0",
						"Log Out Successful. Goodbye John.", "Enter Username"),
				session("John", "", "SHOWMYACCOUNTS", "LOGOUT"));
	}

	@Test
	void wrongPasswordAsksAgain() {
		assertEquals(lines("Enter Username", "Enter Password", "Checking Details...",
				"Log In Failed. Please try again.", "Enter Username", "Enter Password", "Checking Details...",
				"Log In Successful. What do you want to do?"), session("John", "wrong", "John", ""));
	}

	@Test
	void unknownUserCannotLogIn() {
		assertTrue(session("nobody", "pw").contains("Log In Failed. Please try again."));
	}

	@Test
	void staffSeeTheStaffMenuAtLogin() {
		assertTrue(session("Staff", "staff123").contains("Log In Successful. " + NewBank.STAFF_MENU + "\n"));
	}

	@Test
	void afterLogoutAnotherCustomerCanLogInOnTheSameConnection() {
		String shown = session("John", "", "LOGOUT", "Bhagy", "", "SHOWMYACCOUNTS", "LOGOUT");
		assertTrue(shown.contains("Goodbye John."));
		assertTrue(shown.contains("Savings: 1000.0\nLog Out Successful. Goodbye Bhagy."));
	}

	@Test
	void requestsAreAnsweredByTheBank() {
		assertTrue(session("John", "", "HELLO").endsWith("FAIL: Unknown command\n"));
	}

	// ---- REGISTER ----

	@Test
	void registerAsksForEachDetailAndTheNewCustomerCanLogIn() {
		String shown = session("REGISTER", "Carol Test", "carol", "My Secret Pass1", "carol", "My Secret Pass1",
				"SHOWMYACCOUNTS");
		assertEquals(lines("Enter Username", "Enter Full Name", "Enter Username", "Enter Password", "SUCCESS",
				"Enter Username", "Enter Password", "Checking Details...", "Log In Successful. What do you want to do?",
				"No accounts"), shown);
		assertNotNull(bank.checkLogInDetails("carol", "My Secret Pass1"));
	}

	@Test
	void registerWithSpacesAroundTheCommandStillWorks() {
		assertTrue(session("  REGISTER  ", "Carol Test", "carol", "Passw0rd1").contains("SUCCESS"));
	}

	@Test
	void failedRegistrationShowsTheReasonAndAsksAgain() {
		assertEquals(
				lines("Enter Username", "Enter Full Name", "Enter Username", "Enter Password",
						"FAIL: Username John is already taken", "Enter Username"),
				session("REGISTER", "Someone", "John", "Passw0rd1"));
	}

	@Test
	void oldOneLineRegisterIsExplained() {
		assertEquals(lines("Enter Username", "FAIL: Type REGISTER on its own and you will be asked for each detail",
				"Enter Username"), session("REGISTER Carol carol pw"));
		assertNull(bank.checkLogInDetails("carol", "pw"));
	}

	// ---- the client disconnecting at any point ----

	@ParameterizedTest
	@ValueSource(strings = {"", "John", "REGISTER", "REGISTER|Carol", "REGISTER|Carol|carol", "John|", "John||LOGOUT"})
	void disconnectingAtAnyPromptEndsTheSessionQuietly(String typed) {
		String[] lines = typed.isEmpty() ? new String[0] : typed.split("\\|", -1);
		assertDoesNotThrow(() -> session(lines));
		// a registration that was cut off part way never creates the customer
		assertNull(bank.checkLogInDetails("carol", ""));
	}

	// ---- read and close errors ----

	@Test
	void readErrorEndsTheSessionWithoutCrashing() {
		Reader broken = new Reader() {
			@Override
			public int read(char[] buffer, int offset, int length) throws IOException {
				throw new IOException("connection reset (test)");
			}

			@Override
			public void close() {
			}
		};
		assertEquals("Enter Username\n", session(broken));
	}

	@Test
	void closeErrorIsHandled() {
		Reader closeThrowsIo = new Reader() {
			@Override
			public int read(char[] buffer, int offset, int length) {
				return -1;
			}

			@Override
			public void close() throws IOException {
				throw new IOException("close failed (test)");
			}
		};
		assertEquals("Enter Username\n", session(closeThrowsIo));
		// the handler marks its thread as interrupted after a close error; clear it so
		// later tests on this thread aren't affected
		assertTrue(Thread.interrupted());
	}
}
