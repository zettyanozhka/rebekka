import org.telegram.messenger.rebekka.RebekkaSharedProfilePolicy;

public final class SharedProfilePolicyTest {
    private static int assertions;
    private static void check(boolean value, String label) {
        assertions++;
        if (!value) throw new AssertionError(label);
    }
    public static void main(String[] args) {
        String id = "abcd1234-5678-4abc-9abc-123456789abc";
        String path = "/api/app/shared-profiles/12345/" + id + "/banner";
        String sha = new String(new char[64]).replace('\0', 'a');
        String token = "synthetic_automatic_capability_1234567890";
        check(RebekkaSharedProfilePolicy.validId(12345), "valid ID");
        check(!RebekkaSharedProfilePolicy.validId(0), "zero ID");
        check(!RebekkaSharedProfilePolicy.validId(-12345), "negative ID");
        check(RebekkaSharedProfilePolicy.mayWrite(12345, 12345, token), "same local account and automatic app admission, not verified identity");
        check(!RebekkaSharedProfilePolicy.mayWrite(12345, 45678, token), "account changed");
        check(!RebekkaSharedProfilePolicy.mayWrite(12345, 0, token), "logged out");
        check(!RebekkaSharedProfilePolicy.mayWrite(12345, 12345, null), "no automatic capability");
        check(!RebekkaSharedProfilePolicy.mayWrite(12345, 12345, "12345"), "ID is not a token");
        check(!RebekkaSharedProfilePolicy.mayWrite(12345, 12345, token + "\r\nHost: other"), "header injection");
        check(RebekkaSharedProfilePolicy.validColor(-1), "default color");
        check(RebekkaSharedProfilePolicy.validColor(4095), "max color");
        check(!RebekkaSharedProfilePolicy.validColor(-2), "negative color");
        check(!RebekkaSharedProfilePolicy.validColor(4096), "excess color");
        check(RebekkaSharedProfilePolicy.validStatus(0, 0), "empty/default status");
        check(RebekkaSharedProfilePolicy.validStatus(Long.MAX_VALUE, Integer.MAX_VALUE), "full integer status");
        check(!RebekkaSharedProfilePolicy.validStatus(-1, 0), "negative document");
        check(!RebekkaSharedProfilePolicy.validStatus(1, -1), "negative status expiry");
        check(!RebekkaSharedProfilePolicy.validStatus(1, Long.MAX_VALUE), "overflow status expiry");
        for (String mime : new String[]{"image/jpeg", "image/png", "video/mp4"})
            check(RebekkaSharedProfilePolicy.validMedia(12345, id, path, mime, 1000000, sha), "allowed " + mime);
        check(!RebekkaSharedProfilePolicy.validMedia(12345, id, path, "image/gif", 100, sha), "GIF must be normalized");
        check(!RebekkaSharedProfilePolicy.validMedia(12345, id, path, "image/svg+xml", 100, sha), "no active SVG");
        check(RebekkaSharedProfilePolicy.validMedia(12345, id, path, "image/jpeg", 1000001, sha), "old one MB compression cap removed");
        check(RebekkaSharedProfilePolicy.validMedia(12345, id, path, "image/jpeg", RebekkaSharedProfilePolicy.MAX_MEDIA_BYTES, sha), "safety size inclusive");
        check(!RebekkaSharedProfilePolicy.validMedia(12345, id, path, "image/jpeg", RebekkaSharedProfilePolicy.MAX_MEDIA_BYTES + 1L, sha), "safety size boundary");
        check(!RebekkaSharedProfilePolicy.validMedia(12345, id, path, "image/jpeg", 0, sha), "empty banner");
        check(!RebekkaSharedProfilePolicy.validMedia(12345, id, path + "?token=x", "image/jpeg", 100, sha), "no query token");
        check(!RebekkaSharedProfilePolicy.validMedia(12345, id, "https://foreign.invalid" + path, "image/jpeg", 100, sha), "no external origin");
        check(!RebekkaSharedProfilePolicy.validMedia(12345, id, path.replace("12345", "99999"), "image/jpeg", 100, sha), "media owner exact");
        check(!RebekkaSharedProfilePolicy.validMedia(12345, id, path + "#fragment", "image/jpeg", 100, sha), "no fragment");
        check(!RebekkaSharedProfilePolicy.validMedia(12345, "../" + id, path, "image/jpeg", 100, sha), "no path traversal");
        check(!RebekkaSharedProfilePolicy.validMedia(12345, id, path, "image/jpeg", 100, sha.substring(1)), "SHA length");
        check(!RebekkaSharedProfilePolicy.validMedia(12345, id, path, "image/jpeg", 100, sha.toUpperCase()), "canonical SHA");
        System.out.println("SharedProfilePolicy: " + assertions + " assertions PASS");
    }
}
