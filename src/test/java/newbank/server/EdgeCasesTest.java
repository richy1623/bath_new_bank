package newbank.server;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EdgeCasesTest {

	@TempDir
	Path dir;

	private NewBank bank;
	private final CustomerID bhagy = new CustomerID("Bhagy");
	private final CustomerID staff = new CustomerID("Staff");

	private Path customersFile() {
		return dir.resolve("customers.txt");
	}

	private Path loansFile() {
		return dir.resolve("loans_database.txt");
	}

	private NewBank restart() {
		return new NewBank(customersFile().toString());
	}

	@BeforeEach
	void setUp() {
		bank = restart();
	}

	// Bhagy's loan 1 (500 over 12 months into Savings) is approved: Loan account
	// 00000102 owes 525
	private void approveALoan() {
		assertEquals("SUCCESS: Loan application 1 is Pending", bank.processRequest(bhagy, "APPLYLOAN 500 12 Savings"));
		assertEquals("SUCCESS", bank.processRequest(staff, "APPROVELOAN 1"));
	}

	// ---- requests ----

	@Test
	void missingRegistrationDetailsAreRefused() {
		String reply = "FAIL: Full name, username and password are all required";
		assertEquals(reply, bank.registerCustomer(null, "carol", "PasswOrd1"));
		assertEquals(reply, bank.registerCustomer("Carol", null, "PasswOrd1"));
		assertEquals(reply, bank.registerCustomer("Carol", "carol", null));
	}

	@Test
	void blankRequestIsAnUnknownCommand() {
		assertEquals("FAIL: Unknown command", bank.processRequest(bhagy, "   "));
	}

	@Test
	void showAccountDetailsTakesNoArguments() {
		assertEquals("FAIL: Type SHOWACCOUNTDETAILS", bank.processRequest(bhagy, "SHOWACCOUNTDETAILS all"));
	}

	@Test
	void staffCannotRejectAnAccountThatHoldsMoney() {
		bank.processRequest(staff, "SETSTATUS 00000101 InReview");
		assertEquals("FAIL: Account 00000101 still has money in it, so it cannot be rejected",
				bank.processRequest(staff, "REJECT 00000101"));
		assertEquals("Savings | 00000101 | InReview | 1000.0", bank.processRequest(bhagy, "SHOWACCOUNTDETAILS"));
	}

	// ---- the files ----

	@Test
	void bankStillWorksInMemoryWhenTheFileCannotBeCreated() {
		// the folder doesn't exist, so the first save (and the staff user's save) fail
		NewBank inMemory = new NewBank(dir.resolve("missing").resolve("customers.txt").toString());
		assertNotNull(inMemory.checkLogInDetails("Bhagy", ""));
		assertNotNull(inMemory.checkLogInDetails("Staff", "staff123"));
		assertFalse(Files.exists(dir.resolve("missing")));
	}

	@Test
	void loansAreNotLoadedWhenTheCustomersFileIsDamaged() throws IOException {
		Files.writeString(customersFile(), "this is not a customer\n");
		Files.writeString(loansFile(), "1,Bhagy,500.00,500.00,0.05,12,00000101,PENDING,\n");
		NewBank broken = restart();
		assertEquals("FAIL: Customer data could not be loaded, so new customers cannot be saved right now",
				broken.registerCustomer("Carol", "carol", "Passw0rd1"));
		assertEquals("this is not a customer\n", Files.readString(customersFile()));
		assertEquals("1,Bhagy,500.00,500.00,0.05,12,00000101,PENDING,\n", Files.readString(loansFile()));
	}

	@Test
	void blankLinesInTheCustomersFileAreSkipped() throws IOException {
		Files.writeString(customersFile(), "\n" + Files.readString(customersFile()) + "\n   \n");
		NewBank restarted = restart();
		assertEquals("Savings: 1000.0", restarted.processRequest(bhagy, "SHOWMYACCOUNTS"));
		assertEquals("SUCCESS", restarted.registerCustomer("Carol", "carol", "Passw0rd1"));
	}

	@Test
	void duplicateAccountNumberMeansTheFileIsDamaged() throws IOException {
		// a second customer whose account has Christina's number
		String christina = Files.readAllLines(customersFile()).stream()
				.filter(line -> line.contains("\"username\":\"Christina\"")).findFirst().get();
		Files.writeString(customersFile(), Files.readString(customersFile())
				+ christina.replace("\"username\":\"Christina\"", "\"username\":\"Copy\"") + "\n");
		IOException error = assertThrows(IOException.class,
				() -> new CustomerDatabase(customersFile().toString()).load());
		assertTrue(error.getMessage().contains("Duplicate account number: 00000201"), error.getMessage());
	}

	@Test
	void blankLinesInTheLoansFileAreSkipped() throws IOException {
		approveALoan();
		Files.writeString(loansFile(), "\n" + Files.readString(loansFile()) + "\n");
		assertEquals("1 | 500.00 | 12 months | 00000101 | Approved", restart().processRequest(bhagy, "MYLOANS"));
	}

	@Test
	void loanAccountWithoutItsLoanRecordCannotBeRepaid() throws IOException {
		approveALoan();
		Files.delete(loansFile());
		NewBank restarted = restart();
		// no rate or term to show, and nothing to repay against
		assertEquals("Savings | 00000101 | Active | 1500.0; Loan | 00000102 | Active | 525.0",
				restarted.processRequest(bhagy, "SHOWACCOUNTDETAILS"));
		assertEquals("FAIL: No loan was found for Loan account 00000102",
				restarted.processRequest(bhagy, "DEPOSIT Loan 10"));
	}

	@Test
	void filesThatDisagreeAboutTheDebtStopTheRepayment() throws IOException {
		approveALoan();
		// edited by hand: the loan says 100 is owed, the Loan account says 525
		Files.writeString(loansFile(), Files.readString(loansFile()).replace(",525.00,", ",100.00,"));
		NewBank restarted = restart();
		assertEquals("FAIL: Payment value exceeds the current debt",
				restarted.processRequest(bhagy, "DEPOSIT Loan 200"));
		assertEquals("Savings: 1500.0, Loan: 525.0", restarted.processRequest(bhagy, "SHOWMYACCOUNTS"));
	}

	// ---- limits ----

	@Test
	void loanAccountCannotBeOpenedWhenTheCustomerHas99Accounts() {
		CustomerID carol = new CustomerID("carol");
		assertEquals("SUCCESS", bank.registerCustomer("Carol", "carol", "Passw0rd1")); // ID 5
		bank.processRequest(carol, "NEWACCOUNT Savings");
		bank.processRequest(staff, "APPROVE 00000501");
		bank.processRequest(carol, "DEPOSIT Savings 10");
		// 97 Cheque accounts opened and closed (closed accounts still count)
		for (int position = 2; position <= 98; position++) {
			assertEquals("SUCCESS", bank.processRequest(carol, "NEWACCOUNT Cheque"));
			assertEquals("SUCCESS", bank.processRequest(staff,
					"SETSTATUS " + String.format(Locale.ROOT, "%08d", 500 + position) + " Closed"));
		}
		bank.processRequest(carol, "APPLYLOAN 100 3 Savings");
		bank.processRequest(carol, "NEWACCOUNT Cheque"); // the 99th account
		assertEquals("FAIL: carol cannot open any more accounts, so the Loan account can't be created",
				bank.processRequest(staff, "APPROVELOAN 1"));
		assertEquals("1 | 100.00 | 3 months | 00000501 | Pending", bank.processRequest(carol, "MYLOANS"));
	}

	// ---- model checks ----

	@Test
	void accountNumbersMustBeDigits() {
		Account account = new Account("Savings", 0.0);
		assertThrows(IllegalArgumentException.class, () -> account.setAccountNumber("0000010A"));
		account.setAccountNumber("00000101");
		assertEquals("00000101", account.getAccountNumber());
	}

	@Test
	void transactionAmountIsAlsoAvailableAsADouble() {
		assertEquals(12.5, new Transaction(12.5, LocalDate.of(2026, 12, 3), "Shop").getAmount());
	}

	@Test
	void customerNeedsAPasswordAndAUsername() {
		assertThrows(NullPointerException.class, () -> new Customer(1, "Carol", null, "carol"));
		assertThrows(NullPointerException.class, () -> new Customer(1, "Carol", "PasswOrd1", null));
	}

	@Test
	void savedFileHasOneLinePerCustomer() throws IOException {
		List<String> usernames = Files.readAllLines(customersFile()).stream()
				.map(line -> line.replaceAll(".*\"username\":\"([^\"]+)\".*", "$1")).sorted()
				.collect(Collectors.toList());
		assertEquals(List.of("Bhagy", "Christina", "John", "Staff"), usernames);
	}
}
