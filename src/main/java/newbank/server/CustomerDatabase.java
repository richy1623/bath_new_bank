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
import java.util.*;

/**
 * Saves and loads one customer per line as JSON. Passwords use Argon2 hashes.
 * The older comma-separated format is not supported. Both methods throw
 * IOException on failure, so the caller can undo changes.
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
	private static final JsonMapper MAPPER = JsonMapper.builder().addModule(new JavaTimeModule())
			.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();

	// writes every customer to a temporary file first, then swaps it in, so a
	// failed write
	// never leaves a half-written customers file behind
	public void save(HashMap<String, Customer> customers) throws IOException {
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
