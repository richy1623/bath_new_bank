package newbank.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;

/**
 * Shared SQLite connection and schema support for the bank's local database.
 */
final class SqliteDatabase {

	private SqliteDatabase() {
	}

	static boolean isDatabaseFile(String fileName) {
		return fileName.toLowerCase(Locale.ROOT).endsWith(".db");
	}

	static Connection open(String fileName) throws SQLException, IOException {
		Path path = Path.of(fileName).toAbsolutePath();
		if (Files.isDirectory(path)) {
			throw new IOException(fileName + " is a directory");
		}
		Path parent = path.getParent();
		if (parent != null && !Files.exists(parent)) {
			throw new IOException("Database folder does not exist: " + parent);
		}

		Connection connection = DriverManager.getConnection("jdbc:sqlite:" + path);
		try (Statement statement = connection.createStatement()) {
			try (var versionResult = statement.executeQuery("PRAGMA user_version")) {
				int version = versionResult.next() ? versionResult.getInt(1) : 0;
				if (version > 1) {
					throw new SQLException("Unsupported database schema version " + version);
				}
			}
			statement.execute("PRAGMA foreign_keys = ON");
			statement.execute("CREATE TABLE IF NOT EXISTS customers ("
					+ "username TEXT PRIMARY KEY NOT NULL, payload TEXT NOT NULL)");
			statement.execute("CREATE TABLE IF NOT EXISTS loans ("
					+ "loan_id INTEGER PRIMARY KEY NOT NULL, username TEXT NOT NULL, payload TEXT NOT NULL)");
			statement.execute("CREATE INDEX IF NOT EXISTS loans_username_idx ON loans(username)");
			statement.execute("PRAGMA user_version = 1");
		} catch (SQLException e) {
			try {
				connection.close();
			} catch (SQLException closeError) {
				e.addSuppressed(closeError);
			}
			throw e;
		}
		return connection;
	}

}
