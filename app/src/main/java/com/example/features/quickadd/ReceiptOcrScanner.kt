package com.example.features.quickadd

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.moneymanager.core.importexport.ParsedReceipt
import com.moneymanager.core.importexport.ReceiptTextParser
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device receipt OCR using ML Kit Text Recognition v2 feeding core `ReceiptTextParser`.
 */
class ReceiptOcrScanner(
    private val context: Context,
    private val receiptTextParser: ReceiptTextParser,
) {
    suspend fun scanUri(uri: Uri, targetAccountCurrency: String): ParsedReceipt {
        val image = InputImage.fromFilePath(context, uri)
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val rawText = try {
            suspendCancellableCoroutine<String> { cont ->
                recognizer.process(image)
                    .addOnSuccessListener { result ->
                        if (cont.isActive) cont.resume(result.text)
                    }
                    .addOnFailureListener { error ->
                        if (cont.isActive) cont.resumeWithException(error)
                    }
            }
        } finally {
            recognizer.close()
        }
        return receiptTextParser.parse(rawText, targetAccountCurrency)
    }
}
