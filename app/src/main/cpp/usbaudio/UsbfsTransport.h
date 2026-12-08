// UsbfsTransport.h — UsbTransport sopra usbfs: le stesse ioctl che usano libusb e il driver audio di eXtream.
// Il file descriptor è quello di UsbDeviceConnection.getFileDescriptor(): resta di Android (non si chiude qui).
#pragma once

#include "UsbTransport.h"

namespace usbaudio {

class UsbfsTransport final : public UsbTransport {
public:
    explicit UsbfsTransport(int fd) : mFd(fd) {}

    int control(uint8_t requestType, uint8_t request, uint16_t value, uint16_t index, uint8_t* data, uint16_t length,
                unsigned timeoutMs) override;
    int claimInterface(int iface) override;
    int releaseInterface(int iface) override;
    int setInterface(int iface, int alt) override;
    UsbSpeed speed() override;
    int prepareUrb(IsoUrb& urb) override;
    void releaseUrb(IsoUrb& urb) override;
    int submit(IsoUrb& urb) override;
    int discard(IsoUrb& urb) override;
    int reap(IsoUrb*& urb) override;

private:
    int mFd;
};

} // namespace usbaudio
