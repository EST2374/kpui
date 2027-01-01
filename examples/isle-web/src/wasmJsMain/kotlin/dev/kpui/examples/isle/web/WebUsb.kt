package dev.kpui.examples.isle.web

import dev.kpui.examples.apps.installer.PhoneState
import dev.kpui.examples.apps.installer.adb.AdbPipe
import dev.kpui.examples.apps.installer.adb.UsbPhone
import dev.kpui.examples.apps.installer.adb.UsbPhones
import dev.kpui.examples.apps.installer.adb.UsbRefused
import kotlinx.coroutines.await
import kotlin.js.Promise

/**
 * The phones with USB debugging on, through WebUSB, which only browsers made from Chromium have.
 * A page sees a phone once the user picked it in the browser's list, and from then on whenever it
 * is plugged in.
 */
internal object WebUsbPhones : UsbPhones {
    override val problem: String?
        get() = when {
            !hasWebUsb() && !isSecure() -> "The page was not opened over https."
            !hasWebUsb() -> "It has no WebUSB, which this page needs."
            else -> null
        }

    override suspend fun pick() {
        usbPick().await<JsAny?>()
    }

    override suspend fun list(): List<UsbPhone> {
        val devices = usbList().await<JsAny>()
        return List(size(devices)) { WebUsbPhone(itemAt(devices, it)) }
    }
}

private class WebUsbPhone(private val device: JsAny) : UsbPhone {
    override val connection: String = usbConnection(device)
    override val serial: String = usbSerial(device).ifEmpty { connection }

    override suspend fun open(): AdbPipe {
        val opened = usbOpen(device).await<JsAny>()
        return when (failureOf(opened)) {
            "" -> WebUsbPipe(opened)
            // The browser may not open the device's file; only Linux keeps it from a user who is there.
            "SecurityError" -> throw UsbRefused(if (onLinux()) PhoneState.NoPermission else PhoneState.InUse)
            "NotFoundError" -> throw UsbRefused(PhoneState.Offline)
            else -> throw UsbRefused(PhoneState.InUse)
        }
    }
}

/** The two bulk endpoints of a phone's ADB interface. */
private class WebUsbPipe(private val opened: JsAny) : AdbPipe {
    override suspend fun send(bytes: ByteArray) {
        usbSend(opened, latinOf(bytes)).await<JsAny?>()
    }

    override suspend fun receive(size: Int): ByteArray = bytesOf(usbReceive(opened, size).await<JsString>().toString())

    override fun close() = usbClose(opened)
}

private fun hasWebUsb(): Boolean = js("!!navigator.usb")

private fun isSecure(): Boolean = js("isSecureContext")

private fun onLinux(): Boolean = js("/Linux|CrOS/.test(navigator.userAgent)")

private fun size(list: JsAny): Int = js("list.length")

private fun itemAt(list: JsAny, index: Int): JsAny = js("list[index]")

/** Opens the browser's list of the phones that have an ADB interface; closing it without a choice is no failure. */
private fun usbPick(): Promise<JsAny?> = js(
    """navigator.usb.requestDevice({ filters: [{ classCode: 255, subclassCode: 66, protocolCode: 1 }] })
        .then(() => null, e => { if (e.name !== 'NotFoundError') throw e; return null; })""",
)

/** The devices the page may speak to that have an ADB interface: not a phone whose USB debugging is off again. */
private fun usbList(): Promise<JsAny> = js(
    """navigator.usb.getDevices().then(devices => devices.filter(device => device.configurations.some(c =>
        c.interfaces.some(i => i.alternates.some(a => a.interfaceClass === 255 && a.interfaceSubclass === 66 && a.interfaceProtocol === 1)))))""",
)

/** A name for [device] that is another one after it was unplugged: the browser makes a new object for it then. */
private fun usbConnection(device: JsAny): String = js(
    """(() => {
        const known = globalThis.kpuiUsb || (globalThis.kpuiUsb = { names: new WeakMap(), count: 0 });
        if (!known.names.has(device)) known.names.set(device, 'usb-' + ++known.count);
        return known.names.get(device);
    })()""",
)

private fun usbSerial(device: JsAny): String = js("device.serialNumber || ''")

/** Takes the ADB interface of [device]: what the transfers need, or the `failure`'s name where it cannot be had. */
private fun usbOpen(device: JsAny): Promise<JsAny> = js(
    """(async () => {
        // It may be closing still, after a connection that broke.
        await device.kpuiClosing;
        for (const c of device.configurations) for (const i of c.interfaces) for (const a of i.alternates) {
            if (a.interfaceClass !== 255 || a.interfaceSubclass !== 66 || a.interfaceProtocol !== 1) continue;
            const into = a.endpoints.find(e => e.direction === 'in' && e.type === 'bulk');
            const out = a.endpoints.find(e => e.direction === 'out' && e.type === 'bulk');
            if (!into || !out) continue;
            try {
                await device.open();
                if (device.configuration?.configurationValue !== c.configurationValue) await device.selectConfiguration(c.configurationValue);
                await device.claimInterface(i.interfaceNumber);
                if (i.alternate?.alternateSetting !== a.alternateSetting) await device.selectAlternateInterface(i.interfaceNumber, a.alternateSetting);
                return { device, failure: '', into: into.endpointNumber, out: out.endpointNumber, inSize: into.packetSize, outSize: out.packetSize };
            } catch (e) {
                await device.close().catch(() => {});
                return { failure: e.name || 'Error' };
            }
        }
        return { failure: 'NotFoundError' };
    })()""",
)

private fun failureOf(opened: JsAny): String = js("opened.failure")

/** Sends [latin] in one transfer. One that ends with a full packet gets an empty one after it, as `adb` does: else the phone waits for more. */
private fun usbSend(opened: JsAny, latin: String): Promise<JsAny?> = js(
    """(async () => {
        const bytes = new Uint8Array(latin.length);
        for (let i = 0; i < latin.length; i++) bytes[i] = latin.charCodeAt(i);
        const sent = await opened.device.transferOut(opened.out, bytes);
        if (sent.status !== 'ok') throw new Error('USB ' + sent.status);
        if (bytes.length % opened.outSize === 0) await opened.device.transferOut(opened.out, new Uint8Array(0));
        return null;
    })()""",
)

/** The next transfer from the phone. Whole packets are asked for: a phone that sends more than there is room for ends the transfer with an error. */
private fun usbReceive(opened: JsAny, size: Int): Promise<JsString> = js(
    """(async () => {
        const got = await opened.device.transferIn(opened.into, Math.ceil(size / opened.inSize) * opened.inSize);
        if (got.status !== 'ok') throw new Error('USB ' + got.status);
        const bytes = new Uint8Array(got.data.buffer, got.data.byteOffset, got.data.byteLength);
        const parts = [];
        for (let i = 0; i < bytes.length; i += 32768) parts.push(String.fromCharCode.apply(null, bytes.subarray(i, i + 32768)));
        return parts.join('');
    })()""",
)

private fun usbClose(opened: JsAny) { js("{ opened.device.kpuiClosing = opened.device.close().catch(() => {}); }") }
