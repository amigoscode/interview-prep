package com.amigoscode.batching.imports;

/** A line of the uploaded CSV that cannot be read. Becomes a 400 with the line number. */
public class BadCsvException extends RuntimeException {

    private final int line;

    public BadCsvException(int line, String problem) {
        super("Line " + line + ": " + problem);
        this.line = line;
    }

    public int line() {
        return line;
    }
}
