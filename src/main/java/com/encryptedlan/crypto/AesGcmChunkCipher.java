package com.encryptedlan.crypto;

import javax.crypto.Cipher;

import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.security.GeneralSecurityException;

public class AesGcmChunkCipher {
    public byte[] encryptChunk(SecretKey key , byte[] nonce,
                               byte[] aad,byte[] plain ) throws CryptoException {
        try{
            Cipher cipher= Cipher.getInstance("AES/GCM/NoPadding");
            GCMParameterSpec spec = new GCMParameterSpec(128, nonce);
            cipher.init(Cipher.ENCRYPT_MODE , key ,spec);
            cipher.updateAAD(aad);
            return cipher.doFinal(plain);

        } catch (GeneralSecurityException e){
            throw new CryptoException("AES-GCM encryption failed",e); }
    }

    public byte[] decryptChunk( SecretKey key, byte[] nonce ,byte[] aad,
                                byte[] encrypted)throws CryptoException{

        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            GCMParameterSpec spec = new GCMParameterSpec(128, nonce);
            cipher.init(Cipher.DECRYPT_MODE , key ,spec);
            cipher.updateAAD(aad);
            return cipher.doFinal(encrypted);
        }catch (GeneralSecurityException e){
            throw  new CryptoException("AES-GCM decryption failed" ,e);
        }
    }
}