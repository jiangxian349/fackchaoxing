package dev.cx.study.platform;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** The running application's no-backup directory holds only encrypted files.
 * The wrapping key stays in Android Keystore. */
final class AndroidVault {
    private AndroidVault() {}
    private static SecretKey get(String alias, boolean create) throws Exception {
        KeyStore keys=KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        SecretKey existing=(SecretKey)keys.getKey(alias,null);
        if(existing!=null)return existing;
        if(!create)throw new GeneralSecurityException("KEY");
        KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }
    static boolean present(File f) {return f.isFile() || new File(f.getPath()+".bak").isFile();}
    static byte[] read(File file) throws Exception {
        String id="dev.cx.study.wrap.v1."+file.getName();
        if(!present(file) || file.length()>300_000)throw new IOException("STORAGE");
        byte[] data=new AtomicFile(file).readFully();
        if(data.length<28 || data.length>300_000) throw new IOException("INTEGRITY");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,get(id,false),new GCMParameterSpec(128,data,0,12));
        cipher.updateAAD(Native.utf8(id));
        return cipher.doFinal(data,12,data.length-12);
    }
    static void write(File file,byte[] data)throws Exception {
        String id="dev.cx.study.wrap.v1."+file.getName();
        if(data.length>299_972)throw new IOException("length");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,get(id,!present(file)));
        cipher.updateAAD(Native.utf8(id));
        byte[] box=cipher.doFinal(data);
        if(cipher.getIV().length!=12 || box.length!=data.length+16)throw new GeneralSecurityException("KEY");
        AtomicFile store=new AtomicFile(file);
        FileOutputStream out=store.startWrite();
        try {out.write(cipher.getIV());out.write(box);out.getFD().sync();store.finishWrite(out);}
        catch(Exception e){store.failWrite(out);throw e;}
        byte[] check=read(file);
        try{if(!Arrays.equals(data,check))throw new IOException("STORAGE");}
        finally{Arrays.fill(check,(byte)0);}
    }
}
