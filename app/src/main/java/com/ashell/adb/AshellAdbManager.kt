package com.ashell.adb

import android.content.Context
import android.os.Build
import android.sun.security.x509.AlgorithmId
import android.sun.security.x509.CertificateAlgorithmId
import android.sun.security.x509.CertificateExtensions
import android.sun.security.x509.CertificateIssuerName
import android.sun.security.x509.CertificateSerialNumber
import android.sun.security.x509.CertificateSubjectName
import android.sun.security.x509.CertificateValidity
import android.sun.security.x509.CertificateVersion
import android.sun.security.x509.CertificateX509Key
import android.sun.security.x509.KeyIdentifier
import android.sun.security.x509.SubjectKeyIdentifierExtension
import android.sun.security.x509.X500Name
import android.sun.security.x509.X509CertImpl
import android.sun.security.x509.X509CertInfo
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.io.File
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * ADB connection manager backed by LibADB Android. Generates and persists one RSA
 * key/certificate pair in private app storage so paired devices remember Ashell.
 */
class AshellAdbManager(context: Context) : AbsAdbConnectionManager() {
    private val keyFile = File(context.applicationContext.filesDir, "adb_key")
    private val pubFile = File(context.applicationContext.filesDir, "adb_key.pub")
    private val certFile = File(context.applicationContext.filesDir, "adb_cert")

    private var privateKey: PrivateKey
    private var certificate: Certificate

    init {
        setApi(Build.VERSION.SDK_INT)
        setThrowOnUnauthorised(false)
        setTimeout(5, TimeUnit.SECONDS)
        val loaded = runCatching { load() }.getOrNull()
        if (loaded != null) {
            privateKey = loaded.first
            certificate = loaded.second
        } else {
            val pair = generate()
            privateKey = pair.first
            certificate = pair.second
        }
    }

    private fun load(): Pair<PrivateKey, Certificate>? {
        if (!keyFile.exists() || !certFile.exists()) return null
        val key = KeyFactory.getInstance("RSA")
            .generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(certFile.inputStream())
        return key to cert
    }

    private fun generate(): Pair<PrivateKey, Certificate> {
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(2048, SecureRandom())
        val pair: KeyPair = generator.generateKeyPair()
        val pub = pair.public
        val subject = X500Name("CN=Ashell ADB")
        val algorithm = "SHA512withRSA"
        val extensions = CertificateExtensions().apply {
            set("SubjectKeyIdentifier", SubjectKeyIdentifierExtension(KeyIdentifier(pub).identifier))
        }
        val info = X509CertInfo().apply {
            set(X509CertInfo.VERSION, CertificateVersion(2))
            set(X509CertInfo.SERIAL_NUMBER, CertificateSerialNumber(SecureRandom().nextInt() and Int.MAX_VALUE))
            set(X509CertInfo.ALGORITHM_ID, CertificateAlgorithmId(AlgorithmId.get(algorithm)))
            set(X509CertInfo.SUBJECT, CertificateSubjectName(subject))
            set(X509CertInfo.KEY, CertificateX509Key(pub))
            set(X509CertInfo.VALIDITY, CertificateValidity(
                Date(System.currentTimeMillis() - 86_400_000L),
                Date(System.currentTimeMillis() + 10L * 365 * 86_400_000L)
            ))
            set(X509CertInfo.ISSUER, CertificateIssuerName(subject))
            set(X509CertInfo.EXTENSIONS, extensions)
        }
        val cert = X509CertImpl(info)
        cert.sign(pair.private, algorithm)
        keyFile.writeBytes(pair.private.encoded)
        pubFile.writeBytes(pub.encoded)
        certFile.writeBytes(cert.encoded)
        return pair.private to cert
    }

    override fun getPrivateKey(): PrivateKey = privateKey
    override fun getCertificate(): Certificate = certificate
    override fun getDeviceName(): String = "Ashell"
}
