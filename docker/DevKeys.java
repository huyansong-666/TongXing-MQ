import java.nio.file.*;
import java.security.*;
import java.util.Base64;

// One keypair per Compose project, shared read-only by the API replicas.
class DevKeys {
    static void save(String path, String type, byte[] bytes) throws Exception {
        var text = Base64.getMimeEncoder().encodeToString(bytes);
        Files.writeString(Path.of(path), "-----BEGIN "+type+" KEY-----\n"+text+"\n-----END "+type+" KEY-----\n",
            StandardOpenOption.CREATE_NEW);
    }
    public static void main(String[] args) throws Exception {
        if (Files.exists(Path.of("/keys/private.pem")) && Files.exists(Path.of("/keys/public.pem"))) return;
        var generator=KeyPairGenerator.getInstance("RSA");
        generator.initialize(3072);
        var pair=generator.generateKeyPair();
        save("/keys/private.pem","PRIVATE",pair.getPrivate().getEncoded());
        save("/keys/public.pem","PUBLIC",pair.getPublic().getEncoded());
    }
}
