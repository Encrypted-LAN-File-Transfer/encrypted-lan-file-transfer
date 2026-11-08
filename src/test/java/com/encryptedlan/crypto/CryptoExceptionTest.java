package com.encryptedlan.crypto;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

public class CryptoExceptionTest {
    @Test 
    void preservesMessage() {
        CryptoException exception = new CryptoException("Unable to unlock the identity.");
        assertEquals("Unable to unlock the identity.",exception.getMessage());
    }
    @Test 
    void preservesMessageAndCause (){
        Exception originalCause = new Exception("Example underlying failure.");
        CryptoException exception = new CryptoException("Unable to load the identity",originalCause);

        assertEquals("Unable to load the identity", exception.getMessage());
        assertSame(originalCause, exception.getCause());

    }
    
}
