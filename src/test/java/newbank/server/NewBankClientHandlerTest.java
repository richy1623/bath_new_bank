package newbank.server;

import static org.junit.jupiter.api.Assertions.*;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.HashMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NewBankClientHandlerTest {

	@TempDir
	Path dir;

	private Path customersFile;
	private NewBank bank;

	@BeforeEach
	void setUp() {
		customersFile = dir.resolve("customers.txt");
		bank = new NewBank(customersFile.toString());
	}

	// what the client sees; the input ends after the last line
	private String session(String... typed) {
		String input = typed.length == 0 ? "" : String.join("\n", typed) + "\n";
		return session(new StringReader(input));
	}

	private String session(Reader input) {
		StringWriter shown = new StringWriter();
		new NewBankClientHandler(bank, new BufferedReader(input), new PrintWriter(shown, true)).run();
		return shown.toString().replace("\r\n", "\n");
	}

	// ---- logging in, using the bank, logging out ----

	@Test
	void customerLogsInUsesTheBankAndLogsOut() {
		String shown = session("1", "John", "", "1", "10", "3");
		assertTrue(shown.contains("Log In Successful.\n=== Customer Menu ==="));
		assertTrue(shown.contains("Cheque: 250.0"));
		assertTrue(shown.contains("Log Out Successful. Goodbye John.\n=== Welcome to NewBank ==="));
		assertTrue(shown.endsWith("Goodbye!\n"));
	}

	@Test
	void wrongPasswordReturnsToWelcomeMenuAndAllowsRetry() {
		String shown = session("1", "John", "wrong", "1", "John", "", "11");
		assertTrue(shown.contains("Log In Failed. Please try again.\n=== Welcome to NewBank ==="));
		assertTrue(shown.contains("Log In Successful.\n=== Customer Menu ==="));
	}

	@Test
	void unknownUserCannotLogIn() {
		assertTrue(session("1", "nobody", "PasswOrd1").contains("Log In Failed. Please try again."));
	}

	@Test
	void existingUsersWithBackOrExitUsernamesAndPasswordsCanLogIn() throws IOException {
		CustomerDatabase db = new CustomerDatabase(customersFile.toString());
		HashMap<String, Customer> saved = db.load();

		Customer backUser = new Customer(10, "Back Customer", "exit", "back");
		backUser.addAccount(new Account("Savings", 300.0));
		saved.put("back", backUser);

		Customer exitUser = new Customer(11, "Exit Customer", "BACK", "EXIT");
		exitUser.addAccount(new Account("Cheque", 450.0));
		saved.put("EXIT", exitUser);

		db.save(saved);
		bank = new NewBank(customersFile.toString());

		String shown = session(
				// Log in as "back" with password "exit"
				"1", "back", "exit", "1", "10",
				// Log in as "EXIT" with password "BACK"
				"1", "EXIT", "BACK", "1", "10",
				// Log in as Staff and look up both "back" and "EXIT"
				"1", "Staff", "staff123", "8", "back", "8", "EXIT", "9", "3");

		assertTrue(shown.contains("Savings: 300.0"));
		assertTrue(shown.contains("Log Out Successful. Goodbye back."));
		assertTrue(shown.contains("Cheque: 450.0"));
		assertTrue(shown.contains("Log Out Successful. Goodbye EXIT."));
		assertTrue(shown.contains("Customer: Back Customer (Username: back, ID: 10)"));
		assertTrue(shown.contains("Customer: Exit Customer (Username: EXIT, ID: 11)"));
		assertTrue(shown.endsWith("Goodbye!\n"));
	}

	@Test
	void staffSeeTheStaffMenuAtLogin() {
		String shown = session("1", "Staff", "staff123", "10");
		assertTrue(shown.contains("Log In Successful.\n=== Staff Menu ==="));
		assertTrue(shown.contains("8. Look up a customer"));
	}

	@Test
	void afterLogoutAnotherCustomerCanLogInOnTheSameConnection() {
		String shown = session("1", "John", "", "10", "1", "Bhagy", "", "1", "10", "3");
		assertTrue(shown.contains("Log Out Successful. Goodbye John."));
		assertTrue(shown.contains("Savings: 1000.0"));
		assertTrue(shown.contains("Log Out Successful. Goodbye Bhagy."));
	}

	@Test
	void requestsAreAnsweredByTheBank() {
		assertTrue(session("1", "John", "", "2", "11").contains("Cheque | 00000301 | Active | 250.0"));
	}

	// ---- REGISTER ----

	@Test
	void registerAsksForEachDetailAndTheNewCustomerCanLogIn() {
		String shown = session("2", "Carol Test", "carol", "My Secret Pass1", "1", "carol", "My Secret Pass1", "1",
				"11");
		assertTrue(shown.contains("SUCCESS"));
		assertTrue(shown.contains("No accounts"));
		assertNotNull(bank.checkLogInDetails("carol", "My Secret Pass1"));
	}

	@Test
	void registerWithSpacesAroundTheChoiceStillWorks() {
		assertTrue(session("  2  ", "Carol Test", "carol", "Passw0rd1", "3").contains("SUCCESS"));
	}

	@Test
	void failedRegistrationShowsTheReasonAndReturnsToWelcomeMenu() {
		String shown = session("2", "Someone", "John", "Passw0rd1", "3");
		assertTrue(shown.contains("FAIL: Username John is already taken\n=== Welcome to NewBank ==="));
	}

	@Test
	void nonNumericWelcomeInputIsExplainedAndReAsked() {
		String shown = session("REGISTER Carol carol Passw0rd1", "3");
		assertTrue(shown.contains("Invalid choice: please enter a number from 1 to 3:"));
		assertNull(bank.checkLogInDetails("carol", "Passw0rd1"));
	}

	// ---- the client disconnecting at any point ----

	@ParameterizedTest
	@ValueSource(strings = {"", "1", "1|John", "2", "2|Carol", "2|Carol|carol", "1|John|", "1|John||10"})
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
		assertTrue(session(broken).startsWith("=== Welcome to NewBank ===\n"));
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
		assertTrue(session(closeThrowsIo).startsWith("=== Welcome to NewBank ===\n"));
		// the handler marks its thread as interrupted after a close error; clear it so
		// later tests on this thread aren't affected
		assertTrue(Thread.interrupted());
	}
}
