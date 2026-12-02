package com.freeturn.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VkAccountStoreTest {

    @Test
    fun buildsHeaderFromBothCookies() {
        val header = VkAccountStore.buildCookieHeader(
            "remixlang=0; remixsid=SID123; remixstid=x",
            "p=PVAL; remixsid=SID123"
        )
        assertEquals("remixsid=SID123; p=PVAL", header)
    }

    @Test
    fun waitsUntilBothCookiesExist() {
        assertNull(VkAccountStore.buildCookieHeader("remixlang=0", "p=PVAL"))
        assertNull(VkAccountStore.buildCookieHeader("remixsid=SID", null))
        assertNull(VkAccountStore.buildCookieHeader(null, null))
        assertNull(VkAccountStore.buildCookieHeader("remixsid=DELETED", "p=PVAL"))
    }

    @Test
    fun doesNotConfuseSimilarNames() {
        // "pp=" и "remixsid_old=" не должны сойти за p и remixsid.
        assertNull(VkAccountStore.buildCookieHeader("remixsid_old=A", "pp=B"))
    }
}
