package com.iptvhub.tv.data.api

import android.util.Log
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Résolveur DNS intelligent avec contournement automatique de la censure et du blocage judiciaire FAI (ARCOM).
 * Interroge en priorité Cloudflare DoH (DNS over HTTPS sur 1.1.1.1 / 1.0.0.1) ou DNS direct si le DNS FAI
 * (Freebox, Orange, SFR, Bouygues) empoisonne le domaine avec une redirection de blocage (ex: 54.246.190.12).
 */
object AntiCensorshipDns : Dns {
    private const val TAG = "AntiCensorshipDns"
    private val cache = ConcurrentHashMap<String, List<InetAddress>>()

    // Liste des adresses IP connues de blocage / redirection FAI en France
    // 54.246.190.12 : serveur Free / ARCOM redirigeant vers offrelegalesports.fr
    private val BLOCKED_SINKHOLE_IPS = setOf(
        "54.246.190.12",
        "127.0.0.1",
        "0.0.0.0"
    )

    // Client HTTP dédié à la résolution DoH sans boucle DNS (se connecte directement à l'IP 1.1.1.1 ou 1.0.0.1)
    private val dohClient by lazy {
        OkHttpClient.Builder()
            .dns(Dns.SYSTEM)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .hostnameVerifier { hostname, _ ->
                hostname == "1.1.1.1" || hostname == "1.0.0.1" || hostname == "cloudflare-dns.com"
            }
            .build()
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val cleanHost = hostname.trim()
        if (cleanHost.isEmpty()) return emptyList()

        // 0. Si c'est déjà une adresse IP numérique (IPv4), retourner directement
        if (cleanHost.matches(Regex("""^\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}$"""))) {
            return listOf(InetAddress.getByName(cleanHost))
        }

        // 1. Vérification dans le cache mémoire local
        cache[cleanHost]?.let { return it }

        // 2. Tenter d'abord la résolution standard du système (pour les domaines non bloqués, TMDB, LAN, etc.)
        try {
            val systemAddresses = Dns.SYSTEM.lookup(cleanHost)
            if (systemAddresses.isNotEmpty()) {
                val hasSinkhole = systemAddresses.any { addr ->
                    BLOCKED_SINKHOLE_IPS.contains(addr.hostAddress)
                }
                if (!hasSinkhole) {
                    cache[cleanHost] = systemAddresses
                    return systemAddresses
                } else {
                    Log.w(TAG, "Blocage FAI détecté pour $cleanHost (IP: ${systemAddresses.map { it.hostAddress }}). Bascule sur Cloudflare DoH...")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Échec résolution DNS standard pour $cleanHost (${e.message}). Bascule sur Cloudflare DoH...")
        }

        // 3. Résolution sécurisée 1 : DNS over HTTPS (DoH) via Cloudflare
        val dohAddresses = resolveViaDoh(cleanHost)
        if (dohAddresses.isNotEmpty()) {
            cache[cleanHost] = dohAddresses
            Log.i(TAG, "Résolution sécurisée Cloudflare DoH réussie pour $cleanHost -> ${dohAddresses.map { it.hostAddress }}")
            return dohAddresses
        }

        // 4. Résolution sécurisée 2 : Requête UDP DNS directe sur 1.1.1.1:53 / 1.0.0.1:53
        val udpAddresses = resolveViaUdpDns(cleanHost)
        if (udpAddresses.isNotEmpty()) {
            cache[cleanHost] = udpAddresses
            Log.i(TAG, "Résolution Cloudflare UDP DNS réussie pour $cleanHost -> ${udpAddresses.map { it.hostAddress }}")
            return udpAddresses
        }

        // Si tout a échoué, relancer la méthode système qui lèvera UnknownHostException
        return Dns.SYSTEM.lookup(cleanHost)
    }

    /**
     * Résout un nom d'hôte via Cloudflare DoH (DNS over HTTPS) JSON API (RFC 8427)
     */
    private fun resolveViaDoh(hostname: String): List<InetAddress> {
        val endpoints = listOf(
            "https://1.1.1.1/dns-query?name=$hostname&type=A",
            "https://1.0.0.1/dns-query?name=$hostname&type=A"
        )

        for (url in endpoints) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("Accept", "application/dns-json")
                    .build()

                dohClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string() ?: ""
                        val json = JSONObject(body)
                        val status = json.optInt("Status", -1)
                        if (status == 0 && json.has("Answer")) {
                            val answers = json.getJSONArray("Answer")
                            val result = mutableListOf<InetAddress>()
                            for (i in 0 until answers.length()) {
                                val item = answers.getJSONObject(i)
                                val type = item.optInt("type", 0)
                                if (type == 1) { // Type 1 = A (IPv4)
                                    val ipStr = item.optString("data", "")
                                    if (ipStr.isNotBlank() && !BLOCKED_SINKHOLE_IPS.contains(ipStr)) {
                                        try {
                                            result.add(InetAddress.getByName(ipStr))
                                        } catch (_: Exception) {}
                                    }
                                }
                            }
                            if (result.isNotEmpty()) return result
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Erreur DoH sur $url: ${e.message}")
            }
        }
        return emptyList()
    }

    /**
     * Résout un nom d'hôte via un paquet DNS UDP standard envoyé directement à 1.1.1.1:53
     */
    private fun resolveViaUdpDns(hostname: String): List<InetAddress> {
        val dnsServers = listOf("1.1.1.1", "1.0.0.1")
        for (serverIp in dnsServers) {
            try {
                val queryPacket = buildDnsQuery(hostname)
                DatagramSocket().use { socket ->
                    socket.soTimeout = 4000
                    val serverAddr = InetAddress.getByName(serverIp)
                    val sendPacket = DatagramPacket(queryPacket, queryPacket.size, serverAddr, 53)
                    socket.send(sendPacket)

                    val buffer = ByteArray(512)
                    val receivePacket = DatagramPacket(buffer, buffer.size)
                    socket.receive(receivePacket)

                    val answers = parseDnsResponse(buffer, receivePacket.length)
                    if (answers.isNotEmpty()) {
                        return answers
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Erreur DNS UDP vers $serverIp: ${e.message}")
            }
        }
        return emptyList()
    }

    private fun buildDnsQuery(hostname: String): ByteArray {
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)
        dos.writeShort(0x1234) // Transaction ID
        dos.writeShort(0x0100) // Flags: recursion desired
        dos.writeShort(1)      // QDCOUNT
        dos.writeShort(0)      // ANCOUNT
        dos.writeShort(0)      // NSCOUNT
        dos.writeShort(0)      // ARCOUNT

        // QNAME
        for (part in hostname.split(".")) {
            if (part.isNotEmpty()) {
                val bytes = part.toByteArray(Charsets.US_ASCII)
                dos.writeByte(bytes.size)
                dos.write(bytes)
            }
        }
        dos.writeByte(0) // Fin de QNAME

        // QTYPE = A (1), QCLASS = IN (1)
        dos.writeShort(1)
        dos.writeShort(1)
        dos.flush()
        return baos.toByteArray()
    }

    private fun parseDnsResponse(data: ByteArray, length: Int): List<InetAddress> {
        if (length < 12) return emptyList()
        val stream = DataInputStream(data.inputStream())
        stream.skipBytes(2) // ID
        val flags = stream.readUnsignedShort()
        if ((flags and 0x8000) == 0) return emptyList() // Not a response
        val qdCount = stream.readUnsignedShort()
        val anCount = stream.readUnsignedShort()
        stream.skipBytes(4) // NSCOUNT & ARCOUNT

        // Skip Question section
        for (i in 0 until qdCount) {
            while (true) {
                val len = stream.readUnsignedByte()
                if (len == 0) break
                stream.skipBytes(len)
            }
            stream.skipBytes(4) // QTYPE & QCLASS
        }

        val ips = mutableListOf<InetAddress>()
        for (i in 0 until anCount) {
            val lenOrPointer = stream.readUnsignedByte()
            if ((lenOrPointer and 0xC0) == 0xC0) {
                stream.readByte() // Offset byte
            } else {
                var len = lenOrPointer
                while (len > 0) {
                    stream.skipBytes(len)
                    len = stream.readUnsignedByte()
                }
            }
            val type = stream.readUnsignedShort()
            stream.readUnsignedShort() // Class
            stream.readInt()           // TTL
            val dataLen = stream.readUnsignedShort()
            if (type == 1 && dataLen == 4) { // Type A (IPv4)
                val ipBytes = ByteArray(4)
                stream.readFully(ipBytes)
                val ip = InetAddress.getByAddress(ipBytes)
                if (!BLOCKED_SINKHOLE_IPS.contains(ip.hostAddress)) {
                    ips.add(ip)
                }
            } else {
                stream.skipBytes(dataLen)
            }
        }
        return ips
    }
}
