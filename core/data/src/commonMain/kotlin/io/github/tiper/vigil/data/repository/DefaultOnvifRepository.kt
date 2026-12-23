package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.data.onvif.OnvifClient
import io.github.tiper.vigil.data.onvif.MulticastLock
import io.github.tiper.vigil.data.onvif.Sadp
import io.github.tiper.vigil.data.onvif.holding
import io.github.tiper.vigil.data.onvif.WsDiscovery
import io.github.tiper.vigil.data.network.deviceAddresses
import io.github.tiper.vigil.data.network.interfaceAddresses
import io.github.tiper.vigil.data.network.onLocalNetworks
import io.github.tiper.vigil.data.onvif.joinedMulticastProbe
import io.github.tiper.vigil.data.onvif.multicastProbe
import io.github.tiper.vigil.data.onvif.neighbours
import io.github.tiper.vigil.data.onvif.unicastProbe
import io.github.tiper.vigil.data.onvif.ServiceFinder
import io.github.tiper.vigil.data.onvif.wsDiscoverySupported
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.data.remote.CameraHttpException
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.CameraInfo
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.SoundSensitivity
import io.github.tiper.vigil.domain.model.OnvifDevice
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.repository.OnvifRepository
import io.github.tiper.vigil.sync.DnsSd
import io.github.tiper.vigil.sync.MdnsSocket
import kotlin.time.Duration
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow

@Inject
@ContributesBinding(AppScope::class)
internal class DefaultOnvifRepository(
    private val client: OnvifClient,
    private val http: CameraHttpDataSource,
    private val finder: ServiceFinder,
    private val multicast: MulticastLock,
) : OnvifRepository {

    override val isDiscoverySupported: Boolean get() = wsDiscoverySupported

    /** ONVIF devices, Hikvision's with ONVIF off, and cameras that only announce RTSP over mDNS, as Dafang Hacks does. */
    override suspend fun discover(timeout: Duration): List<DiscoveredDevice> {
        // Saying nothing was found would send the user to look at a camera that may be fine.
        checkOnANetwork(deviceAddresses())
        return multicast.holding { search(timeout) }
    }

    private suspend fun search(timeout: Duration): List<DiscoveredDevice> = coroutineScope {
        val onvif = async {
            multicastProbe(WsDiscovery.probe().encodeToByteArray(), WsDiscovery.GROUP, WsDiscovery.PORT, timeout)
                .flatMap { (_, reply) -> WsDiscovery.parse(reply.decodeToString()) }
        }
        // Asked one by one as well, on Wi-Fi and cable: a phone running Vigil as a camera drops multicast while its screen is off.
        val asked = async {
            catching { unicastProbe(WsDiscovery.probe().encodeToByteArray(), neighbours(interfaceAddresses().onLocalNetworks()), WsDiscovery.PORT, timeout) }.getOrDefault(emptyList())
                .flatMap { (_, reply) -> WsDiscovery.parse(reply.decodeToString()) }
        }
        // Hikvision's come with ONVIF turned off, but answer their maker's own discovery.
        val hikvision = async {
            catching { joinedMulticastProbe(Sadp.probe().encodeToByteArray(), Sadp.GROUP, Sadp.PORT, timeout) }.getOrDefault(emptyList())
                .mapNotNull { (from, reply) -> Sadp.parse(reply.decodeToString(), from) }
        }
        val rtsp = async {
            multicastProbe(DnsSd.query(RTSP_SERVICE), MdnsSocket.GROUP, MdnsSocket.PORT, timeout)
                .flatMap { (from, reply) -> DnsSd.services(reply, from, RTSP_SERVICE) }
        }
        // Phones running Vigil as a camera only answer the system's own browser.
        val system = async { catching { finder.find(RTSP_SERVICE, timeout) }.getOrDefault(emptyList()) }
        val announced = (rtsp.await() + system.await()).map { DiscoveredDevice("rtsp://${it.host}:${it.port}", name = it.instance) }
        onvif.await() + asked.await() + hikvision.await() + announced
    }

    override suspend fun inspect(deviceServiceUrl: String, credentials: Credentials?): OnvifDevice =
        client.inspect(deviceServiceUrl, credentials)

    override suspend fun restart(binding: OnvifBinding, credentials: Credentials?) =
        client.reboot(binding.deviceServiceUrl, credentials)

    override suspend fun info(binding: OnvifBinding, credentials: Credentials?): CameraInfo =
        client.information(binding.deviceServiceUrl, credentials)

    override suspend fun setClock(binding: OnvifBinding, credentials: Credentials?) =
        client.setClock(binding.deviceServiceUrl, credentials)

    override suspend fun goHome(binding: OnvifBinding, credentials: Credentials?) =
        client.goHome(binding.deviceServiceUrl, binding.profileToken, credentials)

    override suspend fun setHome(binding: OnvifBinding, credentials: Credentials?) =
        client.setHome(binding.deviceServiceUrl, binding.profileToken, credentials)

    override suspend fun move(binding: OnvifBinding, credentials: Credentials?, velocity: PtzVelocity) =
        client.move(binding.deviceServiceUrl, binding.profileToken, credentials, velocity)

    override suspend fun step(binding: OnvifBinding, credentials: Credentials?, amount: PtzVelocity) =
        client.step(binding.deviceServiceUrl, binding.profileToken, credentials, amount)

    override suspend fun canZoom(binding: OnvifBinding, credentials: Credentials?): Boolean =
        client.canZoom(binding.deviceServiceUrl, binding.profileToken, credentials)

    override suspend fun stop(binding: OnvifBinding, credentials: Credentials?) =
        client.stop(binding.deviceServiceUrl, binding.profileToken, credentials)

    override suspend fun presets(binding: OnvifBinding, credentials: Credentials?): List<PtzPreset> =
        client.presets(binding.deviceServiceUrl, binding.profileToken, credentials)

    override suspend fun goToPreset(binding: OnvifBinding, credentials: Credentials?, preset: PtzPreset) =
        client.goToPreset(binding.deviceServiceUrl, binding.profileToken, credentials, preset.token)

    override suspend fun savePreset(binding: OnvifBinding, credentials: Credentials?, name: String) =
        client.savePreset(binding.deviceServiceUrl, binding.profileToken, credentials, name)

    override suspend fun deletePreset(binding: OnvifBinding, credentials: Credentials?, preset: PtzPreset) =
        client.deletePreset(binding.deviceServiceUrl, binding.profileToken, credentials, preset.token)

    override fun detections(binding: OnvifBinding, credentials: Credentials?, quietestSound: SoundSensitivity?): Flow<Detection> =
        client.detections(binding.deviceServiceUrl, credentials, quietestSound?.decibels)

    override suspend fun detectionKinds(binding: OnvifBinding, credentials: Credentials?): Set<Detection> =
        catching { client.detectionKinds(binding.deviceServiceUrl, credentials) }.getOrDefault(emptySet())

    override suspend fun snapshot(binding: OnvifBinding, credentials: Credentials?): ByteArray? = catching {
        val uri = client.snapshotUri(binding.deviceServiceUrl, binding.profileToken, credentials) ?: return@catching null
        try {
            http.snapshot(uri, credentials)
        } catch (e: CameraHttpException) {
            if (e.status == 401 || e.status == 403) throw e
            // The camera answered, but not with a picture: it may serve it elsewhere now, after an
            // update say. Asked where once; one that didn't answer isn't, which would only wait again.
            client.forgetSnapshotUri(binding.deviceServiceUrl, binding.profileToken)
            val fresh = client.snapshotUri(binding.deviceServiceUrl, binding.profileToken, credentials)
            if (fresh == null || fresh == uri) throw e
            http.snapshot(fresh, credentials)
        }
    }.getOrNull()

    private companion object {
        const val RTSP_SERVICE = "_rtsp._tcp"
    }
}

/** @throws IllegalStateException if a device with these [addresses] is on no network to look in. */
internal fun checkOnANetwork(addresses: List<String>) = check(addresses.isNotEmpty()) { "This device is on no network" }
