package newbank.server;

import lombok.Getter;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.*;

/**
 * Saves and loads customer records. A .db path uses SQLite; other paths retain
 * the JSON Lines format for legacy imports and file-backed tests. Passwords use
 * Argon2 hashes. Both methods throw IOException on failure so callers can undo
 * changes.
 */
@Getter
public class CustomerDatabase {

	private final String fileName;

	public CustomerDatabase(String fileName) {
		this.fileName = fileName;
	}

	public boolean exists() {
		return new File(fileName).exists();
	}

	boolean isSqlite() {
		return SqliteDatabase.isDatabaseFile(fileName);
	}
	private static final JsonMapper MAPPER = JsonMapper.builder().addModule(new JavaTimeModule())
			.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();

	// writes every customer to a temporary file first, then swaps it in, so a
	// failed write
	// never leaves a half-written customers file behind
	public void save(HashMap<String, Customer> customers) throws IOException {
		if (isSqlite()) {
			saveSqlite(customers);
			return;
		}
		Path target = new File(fileName).toPath();
		if (Files.isDirectory(target)) {
			throw new IOException(fileName + " is a directory");
		}
		Path temp = Files.createTempFile(target.toAbsolutePath().getParent(), "customers", ".tmp");
		try {
			try (BufferedWriter file = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
				for (Customer customer : customers.values()) {
					String customerJson = MAPPER.writeValueAsString(customer);
					file.write(customerJson);
					file.newLine();
				}
			}
			// Fail safely rather than risk partial replacement on unsupported file systems.
			Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (RuntimeException e) {
			throw new IOException("Failed to save customer data", e);
		} finally {
			Files.deleteIfExists(temp);
		}
	}

	// reads the whole file into a new HashMap (the reverse of save).
	// The map is only returned if every line was read successfully, so a bad file
	// never leaves the bank with half of its customers.
	public HashMap<String, Customer> load() throws IOException {
		if (isSqlite()) {
			return loadSqlite();
		}
		HashMap<String, Customer> customers = new HashMap<>();
		try (BufferedReader file = Files.newBufferedReader(Path.of(fileName), StandardCharsets.UTF_8)) {
			String line;
			int lineNumber = 0;
			while ((line = file.readLine()) != null) {
				lineNumber++;
				if (line.trim().isEmpty()) {
					continue;
				}
				try {
					Customer customer = MAPPER.readValue(line, Customer.class);
					if (customers.putIfAbsent(customer.getUsername(), customer) != null) {
						throw new IOException("Duplicate username " + customer.getUsername());
					}
				} catch (Exception e) {
					// a missing field, bad number or bad date means the file is damaged
					throw new IOException("line " + lineNumber + " of " + fileName + " is not valid: " + line, e);
				}
			}
		}
		validateAccountNumbersAreUnique(customers);
		return customers;
	}

	private void saveSqlite(HashMap<String, Customer> customers) throws IOException {
		try (Connection connection = SqliteDatabase.open(fileName)) {
			connection.setAutoCommit(false);
			try (Statement clear = connection.createStatement()) {
				clear.executeUpdate("DELETE FROM customers");
			}
			try (PreparedStatement insert = connection
					.prepareStatement("INSERT INTO customers(username, payload) VALUES (?, ?)")) {
				for (Customer customer : customers.values()) {
					insert.setString(1, customer.getUsername());
					insert.setString(2, MAPPER.writeValueAsString(customer));
					insert.addBatch();
				}
				insert.executeBatch();
			}
			connection.commit();
		} catch (SQLException e) {
			throw new IOException("Failed to save customer data to " + fileName, e);
		}
	}

	private HashMap<String, Customer> loadSqlite() throws IOException {
		HashMap<String, Customer> customers = new HashMap<>();
		try (Connection connection = SqliteDatabase.open(fileName);
				PreparedStatement query = connection
						.prepareStatement("SELECT payload FROM customers ORDER BY username");
				ResultSet rows = query.executeQuery()) {
			while (rows.next()) {
				try {
					Customer customer = MAPPER.readValue(rows.getString("payload"), Customer.class);
					if (customers.putIfAbsent(customer.getUsername(), customer) != null) {
						throw new IOException("Duplicate username " + customer.getUsername());
					}
				} catch (IOException e) {
					throw new IOException("Invalid customer record in " + fileName, e);
				}
			}
		} catch (SQLException e) {
			throw new IOException("Failed to load customer data from " + fileName, e);
		}
		validateAccountNumbersAreUnique(customers);
		return customers;
	}

	private static void validateAccountNumbersAreUnique(HashMap<String, Customer> customers) throws IOException {
		HashSet<String> numbers = new HashSet<>();
		for (Customer customer : customers.values()) {
			for (Account account : customer.getAccounts()) {
				if (!numbers.add(account.getAccountNumber())) {
					throw new IOException("Duplicate account number: " + account.getAccountNumber());
				}
			}
		}
	}
}
