package com.aicode.lancmd.net

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.math.BigInteger
import java.net.Socket
import java.net.InetSocketAddress
import java.security.*
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import java.util.UUID
import javax.net.ssl.*
import javax.security.auth.x500.X500Principal

internal object ClientTls {
    // Local JVM tests supply a real mTLS factory using ephemeral, non-Android keys.
    @set:androidx.annotation.VisibleForTesting
    internal var provider: () -> SSLSocketFactory = { ConnectionManager.tlsFactory() }
    private const val ALIAS = "lancmd-client-p256"
    private const val STORE = "AndroidKeyStore"

    @Synchronized
    private fun identity(): KeyStore.PrivateKeyEntry {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        if (!store.containsAlias(ALIAS)) {
            val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                .setCertificateSubject(X500Principal("CN=LanCmd-" + UUID.randomUUID()))
                .setCertificateSerialNumber(BigInteger(128, SecureRandom()).setBit(0))
                .setCertificateNotBefore(Date(System.currentTimeMillis() - 86400000L))
                .setCertificateNotAfter(Date(System.currentTimeMillis() + 3650L * 86400000))
                .build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE).apply {
                initialize(spec)
                generateKeyPair()
            }
        }
        return store.getEntry(ALIAS, null) as KeyStore.PrivateKeyEntry
    }

    fun fingerprint(der: ByteArray) = MessageDigest.getInstance("SHA-256")
        .digest(der).joinToString("") { "%02x".format(it) }

    fun publicCertificate(): Pair<String, String> {
        val der = identity().certificate.encoded
        return Base64.encodeToString(der, Base64.NO_WRAP) to fingerprint(der)
    }

    // Cache only the certificate and the Keystore handle. Re-read host pins on every connection.
    private val entry by lazy { identity() }

    internal class UnknownHost(val pin: String) : CertificateException("请先核对电脑指纹")

    fun factory(pins: Set<String>, key: KeyStore.PrivateKeyEntry? = if (pins.isEmpty()) null else entry): SSLSocketFactory {
        val managers = if (key == null) emptyArray() else arrayOf<KeyManager>(keyManager(key))
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                throw CertificateException("仅用于验证电脑")
            }
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                val cert = chain.firstOrNull() ?: throw CertificateException("电脑没有提供证书")
                cert.checkValidity()
                val pin = fingerprint(cert.encoded)
                if (pin !in pins) throw UnknownHost(pin)
            }
        }
        return SSLContext.getInstance("TLS").apply {
            init(managers, arrayOf(trust), null)
        }.socketFactory
    }

    private fun keyManager(key: KeyStore.PrivateKeyEntry): KeyManager {
        return object : X509ExtendedKeyManager() {
            override fun getPrivateKey(alias: String) = key.privateKey.takeIf { alias == ALIAS }
            override fun getCertificateChain(alias: String) = arrayOf(key.certificate as X509Certificate).takeIf { alias == ALIAS }
            override fun getClientAliases(type: String, issuers: Array<out Principal>?) =
                arrayOf(ALIAS).takeIf { type == "EC" }
            override fun chooseClientAlias(types: Array<out String>, issuers: Array<out Principal>?, socket: Socket?) =
                ALIAS.takeIf { "EC" in types }
            override fun chooseEngineClientAlias(types: Array<out String>, issuers: Array<out Principal>?, engine: SSLEngine?) =
                chooseClientAlias(types, issuers, null)
            override fun getServerAliases(type: String, issuers: Array<out Principal>?) = null
            override fun chooseServerAlias(type: String, issuers: Array<out Principal>?, socket: Socket?) = null
        }
    }

    // A one-shot channel, pinned to exactly the certificate just compared on the
    // phone. No commands and no invitation secret before successful host verification.
    fun enroll(host: String, port: Int, pin: String, code: String,
               via: android.net.Network?, phone: Pair<String, String> = publicCertificate()) {
        require(code.matches(Regex("[0-9]{8}")))
        val factory = factory(setOf(pin), key = null)
        Socket().use { socket ->
            via?.bindSocket(socket)
            socket.connect(InetSocketAddress(host, port), 6000)
            socket.getOutputStream().write('P'.code)
            connect(socket, host, port, factory).use { tls ->
                tls.soTimeout = 6000
                val out = tls.outputStream
                out.write("$code ${phone.first}\n".toByteArray(Charsets.US_ASCII))
                out.flush()
                val response = tls.inputStream
                for (expected in phone.second + "\n") {
                    if (response.read() != expected.code) throw IOException("配对码错误或已失效，请核对后重试")
                }
            }
        }
    }

    fun connect(socket: Socket, host: String, port: Int, factory: SSLSocketFactory): SSLSocket {
        val tls = factory.createSocket(socket, host, port, true) as SSLSocket
        try {
            tls.enabledProtocols = tls.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
            tls.soTimeout = 10_000
            tls.startHandshake()
            tls.soTimeout = 0
            return tls
        } catch (e: Exception) {
            tls.close()
            val unknown = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<UnknownHost>().firstOrNull()
            if (unknown != null) throw IOException("电脑指纹未信任或已变更，请在电脑列表点「连接」核对", unknown)
            throw IOException("认证失败，请确认电脑已启动「添加手机」或检查授权", e)
        }
    }
}
