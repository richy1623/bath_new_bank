package newbank.coverage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Writes COVERAGE.md from a JaCoCo run. It is run by the "coverage" Maven
 * profile, after the JaCoCo report:
 *
 * <pre>
 * mvn clean verify -Pcoverage
 * </pre>
 *
 * Arguments: the build folder (target), and the Markdown file to write. It
 * reads target/site/jacoco/jacoco.csv and the Surefire results in
 * target/surefire-reports. It is not a test, so Surefire doesn't run it (its
 * name doesn't end in Test), and it isn't part of the server JAR.
 */
public final class CoverageMarkdown {

	// the team's target, for lines
	static final double TARGET = 95.0;

	private CoverageMarkdown() {
	}

	// covered/missed counts for one row of jacoco.csv (or a sum of rows)
	static final class Counts {
		long instructionMissed, instructionCovered, branchMissed, branchCovered, lineMissed, lineCovered, methodMissed,
				methodCovered;

		void add(Counts other) {
			instructionMissed += other.instructionMissed;
			instructionCovered += other.instructionCovered;
			branchMissed += other.branchMissed;
			branchCovered += other.branchCovered;
			lineMissed += other.lineMissed;
			lineCovered += other.lineCovered;
			methodMissed += other.methodMissed;
			methodCovered += other.methodCovered;
		}

		double linePercent() {
			return percent(lineCovered, lineMissed);
		}
	}

	public static void main(String[] args) throws IOException {
		if (args.length != 2) {
			throw new IllegalArgumentException("Usage: CoverageMarkdown <build folder> <output .md file>");
		}
		Path build = Paths.get(args[0]);
		Path csv = build.resolve("site").resolve("jacoco").resolve("jacoco.csv");
		if (!Files.exists(csv)) {
			// thrown, not System.exit, because this runs inside Maven's JVM
			throw new IllegalStateException(csv + " not found: run mvn clean verify -Pcoverage");
		}
		String markdown = render(Files.readAllLines(csv, StandardCharsets.UTF_8),
				testResults(build.resolve("surefire-reports")), LocalDate.now());
		Files.writeString(Paths.get(args[1]), markdown, StandardCharsets.UTF_8);
		System.out.println("Wrote " + args[1]);
	}

	// tests run, failures (including errors) and skipped, from the Surefire XML
	// reports
	static long[] testResults(Path reports) throws IOException {
		long[] totals = new long[3];
		if (!Files.isDirectory(reports)) {
			return totals;
		}
		try (DirectoryStream<Path> files = Files.newDirectoryStream(reports, "TEST-*.xml")) {
			for (Path file : files) {
				String xml = Files.readString(file, StandardCharsets.UTF_8);
				int start = xml.indexOf("<testsuite");
				if (start < 0) {
					continue;
				}
				String tag = xml.substring(start, xml.indexOf('>', start));
				totals[0] += attribute(tag, "tests");
				totals[1] += attribute(tag, "failures") + attribute(tag, "errors");
				totals[2] += attribute(tag, "skipped");
			}
		}
		return totals;
	}

	private static long attribute(String tag, String name) {
		Matcher m = Pattern.compile("\\b" + name + "=\"(\\d+)\"").matcher(tag);
		return m.find() ? Long.parseLong(m.group(1)) : 0;
	}

	static String render(List<String> csvLines, long[] tests, LocalDate date) {
		Counts total = new Counts();
		Map<String, Counts> packages = new TreeMap<>();
		List<String[]> classes = new ArrayList<>();
		for (String line : csvLines.subList(1, csvLines.size())) {
			if (line.trim().isEmpty()) {
				continue;
			}
			// GROUP,PACKAGE,CLASS,INSTRUCTION_MISSED,INSTRUCTION_COVERED,BRANCH_MISSED,
			// BRANCH_COVERED,LINE_MISSED,LINE_COVERED,COMPLEXITY_MISSED,COMPLEXITY_COVERED,
			// METHOD_MISSED,METHOD_COVERED
			String[] f = line.split(",");
			Counts c = new Counts();
			c.instructionMissed = Long.parseLong(f[3]);
			c.instructionCovered = Long.parseLong(f[4]);
			c.branchMissed = Long.parseLong(f[5]);
			c.branchCovered = Long.parseLong(f[6]);
			c.lineMissed = Long.parseLong(f[7]);
			c.lineCovered = Long.parseLong(f[8]);
			c.methodMissed = Long.parseLong(f[11]);
			c.methodCovered = Long.parseLong(f[12]);
			total.add(c);
			packages.computeIfAbsent(f[1], p -> new Counts()).add(c);
			classes.add(new String[]{f[1] + "." + f[2], line});
		}

		StringBuilder md = new StringBuilder();
		md.append("# Test coverage\n\n");
		md.append("This file is generated. To update it, run `mvn clean verify -Pcoverage` and commit the new ")
				.append("`COVERAGE.md`. Please don't edit it by hand.\n\n");
		md.append("Generated on ").append(date).append(". Target: at least **").append(format(TARGET))
				.append("%** of lines.\n\n");

		boolean meets = total.linePercent() >= TARGET;
		md.append("**Lines: ").append(format(total.linePercent())).append("%, ").append(meets ? "meets" : "below")
				.append(" the ").append(format(TARGET)).append("% target.**\n\n");
		md.append("**Tests:** ").append(tests[0]).append(" run, ").append(tests[1]).append(" failed, ").append(tests[2])
				.append(" skipped.\n\n");

		md.append("| | Lines | Branches | Instructions | Methods |\n");
		md.append("|---|---|---|---|---|\n");
		md.append("| Covered | ").append(cell(total.lineCovered, total.lineMissed)).append(" | ")
				.append(cell(total.branchCovered, total.branchMissed)).append(" | ")
				.append(cell(total.instructionCovered, total.instructionMissed)).append(" | ")
				.append(cell(total.methodCovered, total.methodMissed)).append(" |\n\n");

		md.append("## By package\n\n");
		md.append("| Package | Lines | Branches | Missed lines |\n");
		md.append("|---|---|---|---|\n");
		for (Map.Entry<String, Counts> p : packages.entrySet()) {
			Counts c = p.getValue();
			md.append("| `").append(p.getKey()).append("` | ").append(cell(c.lineCovered, c.lineMissed)).append(" | ")
					.append(cell(c.branchCovered, c.branchMissed)).append(" | ").append(c.lineMissed).append(" |\n");
		}

		md.append("\n## By class\n\nLowest line coverage first.\n\n");
		md.append("| Class | Lines | Branches | Missed lines |\n");
		md.append("|---|---|---|---|\n");
		List<Object[]> rows = new ArrayList<>();
		for (String[] cls : classes) {
			String[] f = cls[1].split(",");
			long lm = Long.parseLong(f[7]);
			long lc = Long.parseLong(f[8]);
			long bm = Long.parseLong(f[5]);
			long bc = Long.parseLong(f[6]);
			rows.add(new Object[]{cls[0].replaceFirst("^newbank\\.", ""), lc, lm, bc, bm});
		}
		rows.sort(Comparator.comparingDouble((Object[] r) -> percent((long) r[1], (long) r[2]))
				.thenComparing(r -> (String) r[0]));
		for (Object[] r : rows) {
			md.append("| `").append(r[0]).append("` | ").append(cell((long) r[1], (long) r[2])).append(" | ")
					.append(cell((long) r[3], (long) r[4])).append(" | ").append(r[2]).append(" |\n");
		}

		md.append("\n## Not measured\n\n");
		md.append("These only wire the console, the sockets and the real data file together. ")
				.append("The logic they call is tested.\n\n");
		md.append("- `newbank.client.ExampleClient`: the console client.\n");
		md.append("- `newbank.server.NewBankServer`: the socket accept loop.\n");
		md.append("- `newbank.server.NewBank.Holder`: the singleton holder, which opens the real data file.\n\n");
		md.append("For the line-by-line report, run the command above and open `target/site/jacoco/index.html` ")
				.append("(it isn't committed).\n");
		return md.toString();
	}

	static double percent(long covered, long missed) {
		long total = covered + missed;
		return total == 0 ? 100.0 : 100.0 * covered / total;
	}

	// "97.9% (1133/1157)", or "-" when there is nothing to cover
	private static String cell(long covered, long missed) {
		long total = covered + missed;
		if (total == 0) {
			return "-";
		}
		return format(percent(covered, missed)) + "% (" + covered + "/" + total + ")";
	}

	private static String format(double value) {
		return String.format(Locale.ROOT, "%.1f", value);
	}
}
