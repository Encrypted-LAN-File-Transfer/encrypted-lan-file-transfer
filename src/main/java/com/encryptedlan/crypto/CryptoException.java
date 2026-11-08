package com.encryptedlan.crypto;

/**
 * Reports a failure during a cryptographic operation.
 */

public class CryptoException extends Exception {

    public CryptoException(String message){
        super(message);
    }

    public CryptoException(String message,Throwable cause){
        super(message,cause);
    }


}
