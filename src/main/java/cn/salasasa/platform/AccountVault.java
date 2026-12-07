package cn.salasasa.platform;

import com.sun.jna.Platform;
import com.sun.jna.platform.win32.Crypt32Util;
import java.io.*;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.*;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Per-instance accounts. Windows uses user-scoped DPAPI. On POSIX the wrapping key
 * is private to the OS user and lives outside the movable game instance. */
public final class AccountVault {
    public record Saved(String name, String password) {
        @Override public String toString() { return "Saved[redacted]"; }
    }
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int LIMIT = 16 * 1024;
    private final Path directory, keyDirectory;
    private final boolean dpapi;

    public AccountVault(Path config) {
        this(config, Path.of(System.getProperty("user.home"),
                Platform.isMac() ? "Library/Application Support" : ".local/share",
                "salasasa-for-minecraft", "keys"), Platform.isWindows());
    }

    AccountVault(Path config, Path keyDirectory, boolean dpapi) {
        this.directory = config.resolve("salasasa/accounts");
        this.keyDirectory = keyDirectory;
        this.dpapi = dpapi;
    }

    private static byte[] scope(SalasasaEnvironment environment, URI endpoint) throws GeneralSecurityException {
        URI accountEndpoint = endpoint.normalize();
        // The two built-in official routes share the same accounts. Keep the encrypted scope
        // used before the host moved, including for deletion. Custom and overridden routes stay separate.
        if (environment.isOfficial() && accountEndpoint.equals(SalasasaEnvironment.OFFICIAL.gameEndpoint()))
            accountEndpoint = SalasasaEnvironment.LEGACY_OFFICIAL_GAME_ENDPOINT;
        return MessageDigest.getInstance("SHA-256").digest(
                ("salasasa-minecraft-account-v1\n" + environment.id() + "\n" + accountEndpoint.toASCIIString())
                        .getBytes(StandardCharsets.UTF_8));
    }

    public Optional<Saved> load(SalasasaEnvironment environment, URI endpoint) throws IOException {
        byte[] clear=null;
        try {
            byte[] scope=scope(environment,endpoint);
            Path file=directory.resolve(HexFormat.of().formatHex(scope)+".bin");
            if (!Files.exists(file,LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
            if (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) || Files.size(file)>LIMIT)
                throw new IOException("账号文件无效");
            byte[] encoded=Files.readAllBytes(file);
            clear=dpapi ? Crypt32Util.cryptUnprotectData(encoded,scope,1,null)
                        : aes(false,encoded,scope);
            try(var in=new DataInputStream(new ByteArrayInputStream(clear))) {
                var result=new Saved(in.readUTF(),in.readUTF());
                if(result.name().isBlank()||result.password().isEmpty()||in.read()!=-1) throw new IOException("账号文件无效");
                return Optional.of(result);
            }
        } catch (GeneralSecurityException | RuntimeException | LinkageError e) {
            throw new IOException("无法解锁已保存的账号");
        } finally { if(clear!=null) Arrays.fill(clear,(byte)0); }
    }

    public void save(SalasasaEnvironment environment, URI endpoint, Saved account) throws IOException {
        if(account.name().isBlank() || account.password().isEmpty()) throw new IOException("缺少账号信息");
        byte[] clear=null;
        try {
            byte[] scope=scope(environment,endpoint);
            var bytes=new ByteArrayOutputStream();
            try(var out=new DataOutputStream(bytes)) { out.writeUTF(account.name()); out.writeUTF(account.password()); }
            clear=bytes.toByteArray();
            byte[] encoded=dpapi ? Crypt32Util.cryptProtectData(clear,scope,1,"Salasasa for Minecraft",null)
                                 : aes(true,clear,scope);
            if(encoded.length>LIMIT) throw new IOException("账号信息过长");
            prepareDirectory(directory);
            Path target=directory.resolve(HexFormat.of().formatHex(scope)+".bin");
            Path temp=Files.createTempFile(directory,"account-",".tmp",privateAccess(directory,false));
            try {
                Files.write(temp,encoded);
                try { Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); }
                catch(AtomicMoveNotSupportedException e) { Files.move(temp,target,StandardCopyOption.REPLACE_EXISTING); }
            } finally { Files.deleteIfExists(temp); }
        } catch (GeneralSecurityException | RuntimeException | LinkageError e) {
            throw new IOException("无法安全保存账号");
        } finally { if(clear!=null) Arrays.fill(clear,(byte)0); }
    }

    public void clear(SalasasaEnvironment environment, URI endpoint) {
        try {
            byte[] scope = scope(environment, endpoint);
            Files.deleteIfExists(directory.resolve(HexFormat.of().formatHex(scope) + ".bin"));
        } catch (GeneralSecurityException | IOException ignored) {}
    }

    private byte[] aes(boolean encrypt,byte[] input,byte[] scope) throws IOException,GeneralSecurityException {
        byte[] raw=key(encrypt);
        try {
            byte[] nonce=new byte[12];
            if(encrypt) RANDOM.nextBytes(nonce);
            else {
                if(input.length<nonce.length+16) throw new IOException("账号文件无效");
                System.arraycopy(input,0,nonce,0,nonce.length);
            }
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(encrypt?Cipher.ENCRYPT_MODE:Cipher.DECRYPT_MODE,new SecretKeySpec(raw,"AES"),
                    new GCMParameterSpec(128,nonce));
            cipher.updateAAD(scope);
            if(!encrypt) return cipher.doFinal(input,nonce.length,input.length-nonce.length);
            byte[] encrypted=cipher.doFinal(input);
            return ByteBuffer.allocate(nonce.length+encrypted.length).put(nonce).put(encrypted).array();
        } finally { Arrays.fill(raw,(byte)0); }
    }

    private byte[] key(boolean create) throws IOException {
        Path file=keyDirectory.resolve("accounts-v1.key");
        if(create && !Files.exists(file,LinkOption.NOFOLLOW_LINKS)) {
            prepareDirectory(keyDirectory);
            Path temp=Files.createTempFile(keyDirectory,"key-",".tmp",privateAccess(keyDirectory,false));
            byte[] raw=new byte[32];
            try {
                RANDOM.nextBytes(raw);
                Files.write(temp,raw);
                // Publish once, after the entire key is written. Multiple game instances can race.
                try { Files.createLink(file,temp); } catch(FileAlreadyExistsException alreadyCreated) {}
            } finally { Arrays.fill(raw,(byte)0); Files.deleteIfExists(temp); }
        }
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) || Files.size(file)!=32)
            throw new IOException("缺少本用户的账号密钥");
        var attrs=Files.getFileAttributeView(file,PosixFileAttributeView.class);
        if(attrs!=null && !PosixFilePermissions.fromString("rw-------").containsAll(attrs.readAttributes().permissions()))
            throw new IOException("账号密钥目录权限不正确");
        return Files.readAllBytes(file);
    }

    private static void prepareDirectory(Path dir) throws IOException {
        Files.createDirectories(dir.getParent());
        try { Files.createDirectory(dir,privateAccess(dir.getParent(),true)); }
        catch(FileAlreadyExistsException e) {
            if(!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS)) throw new IOException("账号存储路径无效");
        }
    }

    private static FileAttribute<?> privateAccess(Path existing,boolean directory) throws IOException {
        if(Files.getFileAttributeView(existing,PosixFileAttributeView.class)!=null)
            return PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(directory?"rwx------":"rw-------"));
        var name=System.getProperty("user.name");
        String domain=System.getenv("USERDOMAIN");
        var owner=existing.getFileSystem().getUserPrincipalLookupService()
                .lookupPrincipalByName(domain==null?name:domain+"\\"+name);
        var ace=AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(owner)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class));
        if(directory) ace.setFlags(AclEntryFlag.DIRECTORY_INHERIT,AclEntryFlag.FILE_INHERIT);
        return new FileAttribute<List<AclEntry>>() {
            public String name() { return "acl:acl"; }
            public List<AclEntry> value() { return List.of(ace.build()); }
        };
    }
}
