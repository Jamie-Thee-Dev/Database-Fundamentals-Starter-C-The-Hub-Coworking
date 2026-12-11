package com.amalitech.hubcoworking;

/**
 * Command-line entry point. It only hands the real environment and console to
 * {@link Demo#launch}, which holds all the logic and is covered by tests; this class is
 * excluded from the coverage check because System.exit cannot run inside a test.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        System.exit(Demo.launch(System.getenv(), System.out, System.err));
    }
}
