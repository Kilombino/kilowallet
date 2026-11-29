package android.net

/** The desktop has no VPN to report to the app (Android: ConnectivityManager): the "VPN is on" note never shows there. */
class Network
class NetworkCapabilities {
    fun hasTransport(t: Int): Boolean = false
    companion object { const val TRANSPORT_VPN = 4 }
}
class ConnectivityManager {
    val activeNetwork: Network? get() = null
    fun getNetworkCapabilities(n: Network?): NetworkCapabilities? = null
}
