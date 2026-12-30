package com.alejandro.mtomaintenance.domain.model;

import java.util.Comparator;

/** El orden en el que una persona espera una lista de nombres con numeros: EP4, EP6, EP10; TRACK 2, TRACK 10. */
public final class NaturalOrder {

    /** Lo que no tiene nombre va al final. */
    public static final Comparator<String> INSTANCE = Comparator.nullsLast(NaturalOrder::compare);

    private NaturalOrder() {
    }

    private static int compare(String one, String other) {
        int i = 0;
        int j = 0;
        while (i < one.length() && j < other.length()) {
            if (isDigit(one.charAt(i)) && isDigit(other.charAt(j))) {
                int endOne = endOfNumber(one, i);
                int endOther = endOfNumber(other, j);
                // Por cifras y no con un parseInt: un codigo puede llevar mas de las que caben en un long.
                String left = withoutZeros(one.substring(i, endOne));
                String right = withoutZeros(other.substring(j, endOther));
                int result = left.length() != right.length() ? Integer.compare(left.length(), right.length()) : left.compareTo(right);
                if (result != 0) {
                    return result;
                }
                i = endOne;
                j = endOther;
            } else {
                int result = Character.compare(Character.toLowerCase(one.charAt(i)), Character.toLowerCase(other.charAt(j)));
                if (result != 0) {
                    return result;
                }
                i++;
                j++;
            }
        }
        return Integer.compare(one.length() - i, other.length() - j);
    }

    private static int endOfNumber(String text, int from) {
        int end = from;
        while (end < text.length() && isDigit(text.charAt(end))) {
            end++;
        }
        return end;
    }

    private static String withoutZeros(String digits) {
        int start = 0;
        while (start < digits.length() - 1 && digits.charAt(start) == '0') {
            start++;
        }
        return digits.substring(start);
    }

    private static boolean isDigit(char character) {
        return character >= '0' && character <= '9';
    }
}
