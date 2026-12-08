package newbank.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqliteDatabaseTest {

	@TempDir
	Path tempDir;

	@Test
	void rejectsNewerSchemaWithoutChangingItsVersion() throws Exception {
		Path database = tempDir.resolve("future.db");
		try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
				var statement = connection.createStatement()) {
			statement.execute("PRAGMA user_version = 2");
		}

		SQLException error = assertThrows(SQLException.class, () -> SqliteDatabase.open(database.toString()));
		assertEquals("Unsupported database schema version 2", error.getMessage());

		try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
				var statement = connection.createStatement();
				var result = statement.executeQuery("PRAGMA user_version")) {
			result.next();
			assertEquals(2, result.getInt(1));
		}
	}
}
