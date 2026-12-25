package com.gregmking.soonersaid

import android.app.Application
import javax.crypto.KeyGenerator

/** Robolectric does not provide Android Keystore. Exercise the same record format with a test-only key. */
internal class TestApplication : Application(), Vault.Owner {
    override val vault = Vault { KeyGenerator.getInstance("AES").generateKey() }
}
