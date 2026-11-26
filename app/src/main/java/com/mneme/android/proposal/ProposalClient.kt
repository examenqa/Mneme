package com.mneme.android.proposal

import android.content.Context
import com.mneme.android.BuildConfig
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class ProposalClient(context: Context) : ProposalGateway {
    private val credentials = ProposalCredentials(context.applicationContext)
    private val endpoint = BuildConfig.PROPOSAL_ENDPOINT.takeUnless(String::isEmpty)?.let { configured ->
        runCatching {
            URI(configured).takeIf {
                it.scheme == "https" && it.host != null && it.rawUserInfo == null &&
                    it.port == -1 && it.rawPath == "/v1/proposals" && it.rawQuery == null && it.rawFragment == null
            }?.toURL()
        }.getOrNull()
    }
    val configured: Boolean get() = endpoint != null
    override val available: Boolean get() = configured && credentials.enrolled

    suspend fun enroll(token: String) = withContext(Dispatchers.IO) {
        check(configured)
        credentials.save(token)
    }

    suspend fun forget() = withContext(Dispatchers.IO) { credentials.clear() }

    override suspend fun generate(request: ProposalRequest): ProposalResult {
        val target = endpoint ?: return ProposalResult.Failure("disabled")
        val body = encodeProposalRequest(request) ?: return ProposalResult.Failure("invalid")
        val token = withContext(Dispatchers.IO) { credentials.read() }
            ?: return ProposalResult.Failure("unauthorized")
        return withTimeoutOrNull(27_000L) {
            send(request, target.openConnection() as HttpsURLConnection, token, body)
        } ?: ProposalResult.Failure("timeout")
    }

    private suspend fun send(
        request: ProposalRequest,
        connection: HttpsURLConnection,
        token: String,
        body: ByteArray,
    ): ProposalResult = suspendCancellableCoroutine { continuation ->
        val work = CoroutineScope(Dispatchers.IO).launch {
            val result = try {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = 6_000
                connection.readTimeout = 26_000
                connection.setFixedLengthStreamingMode(body.size)
                connection.setRequestProperty("Authorization", "Bearer $token")
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setRequestProperty("Accept", "application/json")
                connection.outputStream.use { it.write(body) }
                receive(request, connection)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SocketTimeoutException) {
                ProposalResult.Failure("timeout")
            } catch (_: IOException) {
                // A transport failure can leave the server outcome unknown. Never retry automatically.
                ProposalResult.Failure("temporary")
            } catch (_: RuntimeException) {
                ProposalResult.Failure("invalid_output")
            } finally {
                connection.disconnect()
            }
            continuation.resume(result)
        }
        continuation.invokeOnCancellation {
            work.cancel()
            Dispatchers.IO.dispatch(EmptyCoroutineContext, Runnable { connection.disconnect() })
        }
    }

    private fun receive(request: ProposalRequest, connection: HttpsURLConnection): ProposalResult {
        val invalid = ProposalResult.Failure("invalid_output")
        val status = connection.responseCode
        if (status != 200 && status !in 400..599) return invalid
        if (connection.contentLength > PROPOSAL_HTTP_BYTES || connection.contentType
                ?.substringBefore(';')?.trim()?.equals("application/json", ignoreCase = true) != true
        ) return invalid
        val stream = (if (status == 200) connection.inputStream else connection.errorStream) ?: return invalid
        val output = ByteArrayOutputStream()
        stream.use {
            val bytes = ByteArray(2_048)
            while (true) {
                val read = it.read(bytes)
                if (read == -1) break
                if (read > PROPOSAL_HTTP_BYTES - output.size()) return invalid
                output.write(bytes, 0, read)
            }
        }
        return decodeProposalReply(request, status, output.toByteArray())
    }
}
