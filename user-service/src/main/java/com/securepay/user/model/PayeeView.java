package com.securepay.user.model;

/** What a sender may learn about a recipient before paying: enough to catch a mistyped ID, nothing more. */
public record PayeeView(Long id, String displayName) {

    /** "Asha Menon" -> "Asha M."; a single name is shown in full; blank -> "Customer". */
    public static String mask(String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return "Customer";
        }
        String[] parts = fullName.trim().split("\\s+");
        if (parts.length == 1) {
            return parts[0];
        }
        StringBuilder sb = new StringBuilder(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            sb.append(' ').append(parts[i].substring(0, parts[i].offsetByCodePoints(0, 1))).append('.');
        }
        return sb.toString();
    }
}
