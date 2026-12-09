package newbank.server;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CustomerDatabaseTest {

	// JUnit creates a fresh empty folder for each test and deletes it afterwards
	@TempDir
	Path tempDir;

	private String file(String name) {
		return tempDir.resolve(name).toString();
	}

	@Test
	void existsIsFalseUntilSaved() throws IOException {
		CustomerDatabase db = new CustomerDatabase(file("customers.txt"));
		assertFalse(db.exists());
		db.save(new HashMap<>());
		assertTrue(db.exists());
	}

	@Test
	void savedCustomersLoadBackTheSame() throws IOException {
		HashMap<String, Customer> customers = new HashMap<>();
		Customer bhagy = new Customer(1, "", "", "Bhagy");
		bhagy.addAccount(new Account("Main", 1000.0));
		bhagy.addAccount(new Account("Savings", 50.5));
		customers.put("Bhagy", bhagy);
		customers.put("asmith", new Customer(4, "Alice Smith", "My Secret1", "asmith"));

		CustomerDatabase db = new CustomerDatabase(file("customers.txt"));
		db.save(customers);
		HashMap<String, Customer> loaded = db.load();

		assertEquals(2, loaded.size());
		Customer alice = loaded.get("asmith");
		assertEquals(4, alice.getId());
		assertEquals("Alice Smith", alice.getFullName());
		assertTrue(alice.checkPassword("My Secret1"));
		assertTrue(alice.getAccounts().isEmpty());

		Customer loadedBhagy = loaded.get("Bhagy");
		assertEquals(1, loadedBhagy.getId());
		assertTrue(loadedBhagy.checkPassword(""));
		assertEquals(2, loadedBhagy.getAccounts().size());
		assertEquals("Savings", loadedBhagy.getAccounts().get(1).getAccountName());
		assertEquals(50.5, loadedBhagy.getAccounts().get(1).getBalance());
	}

	@Test
	void emptyFileLoadsNoCustomers() throws IOException {
		Files.writeString(tempDir.resolve("customers.txt"), "");
		assertTrue(new CustomerDatabase(file("customers.txt")).load().isEmpty());
	}

	@Test
	void lineWithBadNumberFailsToLoad() throws IOException {
		Files.writeString(tempDir.resolve("customers.txt"), "one,Bhagy,,,Main:1000.0\n");
		assertThrows(IOException.class, () -> new CustomerDatabase(file("customers.txt")).load());
	}

	@Test
	void saveFailureIsReported() {
		// a folder can't be written to as if it were a file, so the save must fail
		// loudly
		CustomerDatabase db = new CustomerDatabase(tempDir.toString());
		assertThrows(IOException.class, () -> db.save(new HashMap<>()));
	}

	@Test
	void duplicateUsernameInJsonLinesFailsToLoad() throws IOException {
		Path target = tempDir.resolve("customers.txt");
		CustomerDatabase db = new CustomerDatabase(target.toString());
		HashMap<String, Customer> customers = new HashMap<>();
		customers.put("alice", new Customer(1, "Alice", "Secret12", "alice"));
		db.save(customers);
		String saved = Files.readString(target);
		Files.writeString(target, saved, StandardOpenOption.APPEND);

		assertThrows(IOException.class, db::load);
	}

	@Test
	void largeBalancesAndTransactionAmountsRoundTripExactly() throws IOException {
		BigDecimal balance = new BigDecimal("9007199254740993.17");
		BigDecimal amount = new BigDecimal("9007199254740992.13");
		Account account = new Account("Main", balance);
		account.addTransaction(new Transaction(amount, LocalDate.of(2026, 11, 17), "Opening"));
		Customer customer = new Customer(1, "Alice", "Secret12", "alice");
		customer.addAccount(account);
		HashMap<String, Customer> customers = new HashMap<>();
		customers.put("alice", customer);
		CustomerDatabase db = new CustomerDatabase(file("customers.txt"));

		db.save(customers);
		Account loaded = db.load().get("alice").getAccounts().get(0);

		assertEquals(balance, loaded.balanceAmount());
		assertEquals(amount, loaded.getTransactions().get(0).amountValue());
	}

	@Test
	void savedJsonExcludesDerivedFieldsAndPlaintextPassword() throws IOException {
		String password = "a unique plaintext password";
		Customer customer = new Customer(1, "Alice", password, "alice");
		customer.addAccount(new Account("Main", 12.34, customer));
		HashMap<String, Customer> customers = new HashMap<>();
		customers.put("alice", customer);
		Path target = tempDir.resolve("customers.txt");

		new CustomerDatabase(target.toString()).save(customers);
		String saved = Files.readString(target);
		JsonNode json = new ObjectMapper().readTree(saved);
		JsonNode account = json.path("accounts").get(0);

		assertFalse(saved.contains(password));
		assertFalse(json.has("password"));
		assertFalse(json.has("staff"));
		assertTrue(json.hasNonNull("passwordHash"));
		assertFalse(account.has("loan"));
		assertFalse(account.has("active"));
		assertFalse(account.has("customer"));
		assertFalse(account.has("accountId"));
	}

	@Test
	void serializationFailurePreservesExistingFileAndRemovesTemporaryFile() throws IOException {
		Path target = tempDir.resolve("customers.txt");
		CustomerDatabase db = new CustomerDatabase(target.toString());
		HashMap<String, Customer> customers = new HashMap<>();
		customers.put("alice", new Customer(1, "Alice", "Secret12", "alice"));
		db.save(customers);
		byte[] original = Files.readAllBytes(target);
		customers.put("alice", new Customer(1, "Alice", "Secret12", "alice") {
			@Override
			public String getFullName() {
				throw new IllegalStateException("Cannot serialize full name");
			}
		});

		assertThrows(IOException.class, () -> db.save(customers));
		assertArrayEquals(original, Files.readAllBytes(target));
		try (var files = Files.list(tempDir)) {
			assertEquals(Set.of(target), files.collect(Collectors.toSet()));
		}
	}

	@Test
	void largeBalancesAndAmountsNeverUseScientificNotation() {
		Account account = new Account("Main", new BigDecimal("100000000000000000000.00"));
		Transaction transaction = new Transaction(new BigDecimal("-100000000000000000000.00"),
				LocalDate.of(2026, 11, 17), "Withdrawal");

		assertEquals("Main: 100000000000000000000.0", account.toString());
		assertEquals("-100000000000000000000.0 | 2026-11-17 | Withdrawal", transaction.toString());
	}

}
