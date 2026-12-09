package io.nncdevel.utcp.architecture.fixture.coding;

import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.function.BiPredicate;
import java.util.regex.Pattern;

/** Classes for the regular expression rule. */
public final class RegexFixtures {

    private RegexFixtures() {
    }

    /** Violation: uses java.util.regex. */
    public static final class UsesPattern {
        boolean digits(String s) {
            return Pattern.compile("\\d+").matcher(s).matches();
        }
    }

    /** Violation: String#matches. */
    public static final class UsesStringMatches {
        boolean digits(String s) {
            return s.matches("\\d+");
        }
    }

    /** Violation: String#replaceAll and #replaceFirst. */
    public static final class UsesStringReplaceAll {
        String clean(String s) {
            return s.replaceAll("\\s+", " ").replaceFirst("^ ", "");
        }
    }

    /** Violation: String#split with and without a limit. */
    public static final class UsesStringSplit {
        int parts(String s) {
            return s.split(",").length + s.split(",", 2).length;
        }
    }

    /** Violation: a method reference to String#matches. */
    public static final class UsesMethodReference {
        BiPredicate<String, String> matcher() {
            return String::matches;
        }
    }

    /** Violation: Scanner with a string pattern. */
    public static final class UsesScannerDelimiter {
        Scanner scanner(String s) {
            return new Scanner(s).useDelimiter(",");
        }
    }

    /** Allowed: Scanner methods without a pattern argument, named like the pattern methods or not. */
    public static final class UsesScannerWithoutPattern {
        String firstToken(Scanner scanner) {
            return scanner.hasNext() ? scanner.next() : scanner.nextLine();
        }
    }

    /** Violation through java.util.regex only: the Pattern overload of a Scanner pattern method. */
    public static final class UsesScannerPatternOverload {
        Scanner skipComma(Scanner scanner) {
            return scanner.skip(Pattern.compile(","));
        }
    }

    /** Allowed: same-named methods that take no pattern, and literal string operations. */
    public static final class NoRegex {
        String run(Map<String, String> map, List<String> list, String s) {
            map.replaceAll((k, v) -> v.trim());
            list.replaceAll(String::trim);
            return String.join(",", list) + s.replace(",", ";");
        }
    }
}
