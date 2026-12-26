package io.github.tiper.vigil.ui.feed

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.tiper.vigil.core.ui.resources.Res
import io.github.tiper.vigil.core.ui.resources.certificate_new_title
import io.github.tiper.vigil.core.ui.resources.certificate_trust
import io.github.tiper.vigil.core.ui.resources.feed_review_certificate
import io.github.tiper.vigil.domain.model.FeedFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import org.jetbrains.compose.resources.getString

@OptIn(ExperimentalTestApi::class)
class FeedProblemTest {
    /** Whether or not it could be stored: the screen says if it couldn't, and it can be reviewed again. */
    @Test
    fun trustingACertificateClosesItsQuestion() = runComposeUiTest {
        val fingerprint = "ab".repeat(32)
        val trusted = mutableListOf<String>()
        setContent {
            FeedProblem(FeedFailure.NewCertificate, trying = false, onRetry = {}, onEdit = null, certificate = fingerprint, onTrust = { trusted += it })
        }
        val review = getString(Res.string.feed_review_certificate)
        onNodeWithText(review).performClick()
        onNodeWithText(getString(Res.string.certificate_new_title)).assertIsDisplayed()

        onNodeWithText(getString(Res.string.certificate_trust)).performClick()
        onNodeWithText(getString(Res.string.certificate_new_title)).assertDoesNotExist()
        assertEquals(listOf(fingerprint), trusted)
        onNodeWithText(review).assertIsDisplayed()
    }
}
