package cn.salasasa.platform;

import static org.junit.jupiter.api.Assertions.*;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AccountVaultTest {
    @TempDir Path temp;
    final URI custom=URI.create("ws://127.0.0.1:51622/game");
    final AccountVault.Saved one=new AccountVault.Saved("vault-fixture-alpha","random-fixture-secret-123");

    @Test void protectsBothFieldsAndScopesTheAccountToItsDestination() throws Exception {
        Path keyDir=temp.resolve("os-user/keys");
        var store=new AccountVault(temp,keyDir,com.sun.jna.Platform.isWindows());
        var local=SalasasaEnvironment.LOCAL;
        assertTrue(store.load(local,custom).isEmpty());
        store.save(local,custom,one);
        assertEquals(one,new AccountVault(temp,keyDir,com.sun.jna.Platform.isWindows()).load(local,custom).orElseThrow());
        assertTrue(store.load(local,local.gameEndpoint()).isEmpty());
        assertTrue(store.load(SalasasaEnvironment.OFFICIAL,custom).isEmpty());
        Path file=blob();
        String bytes=new String(Files.readAllBytes(file),StandardCharsets.ISO_8859_1);
        assertFalse(bytes.contains(one.name()));
        assertFalse(bytes.contains(one.password()));
        assertFalse(one.toString().contains(one.password()));
        byte[] damaged=Files.readAllBytes(file);
        damaged[damaged.length/2]^=1;
        Files.write(file,damaged);
        assertThrows(IOException.class,()->store.load(local,custom));
    }

    @Test void movableConfigDoesNotContainThePosixWrappingKey() throws Exception {
        Path keyDirectory=temp.resolve("local-user/keys"),game=temp.resolve("instance");
        var store=new AccountVault(game,keyDirectory,false);
        store.save(SalasasaEnvironment.LOCAL,custom,one);
        assertEquals(one,store.load(SalasasaEnvironment.LOCAL,custom).orElseThrow());
        var otherUser=new AccountVault(game,temp.resolve("other-user/keys"),false);
        assertThrows(IOException.class,()->otherUser.load(SalasasaEnvironment.LOCAL,custom));
        Path key=keyDirectory.resolve("accounts-v1.key");
        assertFalse(key.startsWith(game));
        if(Files.getFileAttributeView(key,PosixFileAttributeView.class)!=null)
            assertEquals(PosixFilePermissions.fromString("rw-------"),Files.getPosixFilePermissions(key));
        var replacement=new AccountVault.Saved("second-fixture","changed-fixture-secret");
        store.save(SalasasaEnvironment.LOCAL,custom,replacement);
        assertEquals(replacement,store.load(SalasasaEnvironment.LOCAL,custom).orElseThrow());
    }

    private Path blob() throws IOException {
        try(var files=Files.list(temp.resolve("salasasa/accounts"))) {
            List<Path> blobs=files.toList();
            assertEquals(1,blobs.size());
            return blobs.getFirst();
        }
    }
}
