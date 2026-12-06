package newbank.server;

import static org.junit.jupiter.api.Assertions.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AccountNumberTest {
	@TempDir
	Path dir;

	@Test
	void newAccountsHaveUniqueNumbersAndDetailsExposeThem() {
		NewBank bank = new NewBank(dir.resolve("customers.txt").toString());
		bank.registerCustomer("Alice", "alice", "Passw0rd1");
		CustomerID alice = bank.checkLogInDetails("alice", "Passw0rd1");
		assertEquals("SUCCESS", bank.processRequest(alice, "NEWACCOUNT Savings"));
		assertEquals("SUCCESS", bank.processRequest(alice, "NEWACCOUNT Cheque"));
		assertEquals("Savings | 00000501 | InReview | 0.0; Cheque | 00000502 | InReview | 0.0",
				bank.processRequest(alice, "SHOWACCOUNTDETAILS"));
	}

	@Test
	void malformedMetadataAndNonFiniteBalancesAreRejected() throws IOException {
		Path file = dir.resolve("customers.txt");
		for (String account : new String[]{"Savings:NaN", "Savings:Infinity", "Savings:-1", "Savings:0:123:INVALID",
				"Savings:0:not-a-number:ACTIVE", "Savings:0:123:ACTIVE;Cheque:0:123:ACTIVE"}) {
			Files.writeString(file, "1,alice,Alice,pw," + account + "\n");
			assertThrows(IOException.class, () -> new CustomerDatabase(file.toString()).load(), account);
		}
	}
}
