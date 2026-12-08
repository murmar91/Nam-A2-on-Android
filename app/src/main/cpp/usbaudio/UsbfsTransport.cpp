#include "UsbfsTransport.h"

#include <cerrno>
#include <cstdlib>
#include <cstring>

#include <linux/usbdevice_fs.h>
#include <sys/ioctl.h>

#ifndef USBDEVFS_GET_SPEED
#define USBDEVFS_GET_SPEED _IO('U', 31)
#endif

namespace usbaudio {

int UsbfsTransport::control(uint8_t requestType, uint8_t request, uint16_t value, uint16_t index, uint8_t* data, uint16_t length,
                            unsigned timeoutMs) {
    usbdevfs_ctrltransfer ct{};
    ct.bRequestType = requestType;
    ct.bRequest = request;
    ct.wValue = value;
    ct.wIndex = index;
    ct.wLength = length;
    ct.timeout = timeoutMs;
    ct.data = data;
    const int r = ioctl(mFd, USBDEVFS_CONTROL, &ct);
    return r < 0 ? -errno : r;
}

int UsbfsTransport::claimInterface(int iface) {
    unsigned int i = static_cast<unsigned int>(iface);
    if (ioctl(mFd, USBDEVFS_CLAIMINTERFACE, &i) == 0) return 0;
    const int e = errno;
    if (e != EBUSY) return -e;
    // occupata dal driver audio del kernel (snd-usb-audio): la si stacca, come claimInterface(force = true) di Android
    usbdevfs_ioctl cmd{};
    cmd.ifno = iface;
    cmd.ioctl_code = USBDEVFS_DISCONNECT;
    cmd.data = nullptr;
    ioctl(mFd, USBDEVFS_IOCTL, &cmd);
    if (ioctl(mFd, USBDEVFS_CLAIMINTERFACE, &i) == 0) return 0;
    return -errno;
}

int UsbfsTransport::releaseInterface(int iface) {
    unsigned int i = static_cast<unsigned int>(iface);
    const int r = ioctl(mFd, USBDEVFS_RELEASEINTERFACE, &i);
    const int e = r < 0 ? errno : 0;
    // il kernel può riprendersi l'interfaccia (come releaseInterface() di Android)
    usbdevfs_ioctl cmd{};
    cmd.ifno = iface;
    cmd.ioctl_code = USBDEVFS_CONNECT;
    cmd.data = nullptr;
    ioctl(mFd, USBDEVFS_IOCTL, &cmd);
    return -e;
}

int UsbfsTransport::setInterface(int iface, int alt) {
    usbdevfs_setinterface si{};
    si.interface = static_cast<unsigned int>(iface);
    si.altsetting = static_cast<unsigned int>(alt);
    return ioctl(mFd, USBDEVFS_SETINTERFACE, &si) < 0 ? -errno : 0;
}

UsbSpeed UsbfsTransport::speed() {
    const int r = ioctl(mFd, USBDEVFS_GET_SPEED);
    return r < 0 ? UsbSpeed::Unknown : static_cast<UsbSpeed>(r);
}

int UsbfsTransport::prepareUrb(IsoUrb& u) {
    const size_t size = sizeof(usbdevfs_urb) + static_cast<size_t>(u.numPackets) * sizeof(usbdevfs_iso_packet_desc);
    void* k = std::calloc(1, size);
    if (k == nullptr) return -ENOMEM;
    u.impl = k;
    return 0;
}

void UsbfsTransport::releaseUrb(IsoUrb& u) {
    std::free(u.impl);
    u.impl = nullptr;
}

int UsbfsTransport::submit(IsoUrb& u) {
    auto* k = static_cast<usbdevfs_urb*>(u.impl);
    if (k == nullptr) return -EINVAL;
    std::memset(k, 0, sizeof(usbdevfs_urb));
    k->type = USBDEVFS_URB_TYPE_ISO;
    k->endpoint = u.endpoint;
    k->flags = USBDEVFS_URB_ISO_ASAP;
    k->buffer = u.buffer;
    int total = 0;
    for (int i = 0; i < u.numPackets; ++i) {
        k->iso_frame_desc[i].length = u.packets[i].length;
        k->iso_frame_desc[i].actual_length = 0;
        k->iso_frame_desc[i].status = 0;
        total += static_cast<int>(u.packets[i].length);
    }
    k->buffer_length = total;
    k->number_of_packets = u.numPackets;
    k->usercontext = &u;
    return ioctl(mFd, USBDEVFS_SUBMITURB, k) < 0 ? -errno : 0;
}

int UsbfsTransport::discard(IsoUrb& u) {
    if (u.impl == nullptr) return -EINVAL;
    return ioctl(mFd, USBDEVFS_DISCARDURB, u.impl) < 0 ? -errno : 0;
}

int UsbfsTransport::reap(IsoUrb*& out) {
    usbdevfs_urb* k = nullptr;
    if (ioctl(mFd, USBDEVFS_REAPURB, &k) < 0) return -errno;
    if (k == nullptr) return -EIO;
    auto* u = static_cast<IsoUrb*>(k->usercontext);
    u->status = k->status;
    for (int i = 0; i < u->numPackets; ++i) {
        u->packets[i].actualLength = k->iso_frame_desc[i].actual_length;
        u->packets[i].status = static_cast<int32_t>(k->iso_frame_desc[i].status);
    }
    out = u;
    return 0;
}

} // namespace usbaudio
