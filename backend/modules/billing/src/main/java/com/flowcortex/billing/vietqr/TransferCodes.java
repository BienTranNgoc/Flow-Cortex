package com.flowcortex.billing.vietqr;

import java.security.SecureRandom;
import java.util.regex.Pattern;

/** The code a payer puts in the transfer content: the only thing a bank notice is matched on. */
final class TransferCodes {

    // No 0, 1, I or O, which a person reading the code back confuses.
    private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String PREFIX = "FC";
    private static final int RANDOM_CHARACTERS = 10;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Finds a code at every position of an upper-case text; group 1 is the code. */
    static final Pattern ANYWHERE =
            Pattern.compile("(?=(" + PREFIX + "[" + ALPHABET + "]{" + RANDOM_CHARACTERS + "}))");

    private TransferCodes() {
    }

    static String next() {
        StringBuilder code = new StringBuilder(PREFIX);
        for (int i = 0; i < RANDOM_CHARACTERS; i++) {
            code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }
}
