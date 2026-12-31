package com.aicode.lancmd

import com.aicode.lancmd.net.ClientTls
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assume.assumeNotNull
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import javax.net.ssl.SSLServerSocket

private object TestTls {
    val server = HeldCertificate.Builder().commonName("localhost").build()
    val phone = HeldCertificate.Builder().commonName("phone").build()
    val identity = KeyStore.PrivateKeyEntry(phone.keyPair.private, arrayOf(phone.certificate))
    val serverContext = HandshakeCertificates.Builder().heldCertificate(server)
        .addTrustedCertificate(phone.certificate).build().sslContext()
}

internal fun testTlsServer(trustServer: Boolean = true): ServerSocket {
    val pin = if (trustServer) ClientTls.fingerprint(TestTls.server.certificate.encoded) else "0".repeat(64)
    ClientTls.provider = { ClientTls.factory(setOf(pin), TestTls.identity) }
    return (TestTls.serverContext.serverSocketFactory.createServerSocket(0, 50,
        InetAddress.getByName("127.0.0.1")) as SSLServerSocket).apply { needClientAuth = true }
}

internal fun useLiveTls() {
    val dir = System.getenv("LANCMD_TEST_TLS_DIR")
    assumeNotNull(dir)
    val cert = File(dir, "phone.der").inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
    val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(File(dir, "test.pk8").readBytes()))
    val pin = File(dir, "pin.txt").readText().trim()
    ClientTls.provider = { ClientTls.factory(setOf(pin), KeyStore.PrivateKeyEntry(key, arrayOf(cert))) }
}
