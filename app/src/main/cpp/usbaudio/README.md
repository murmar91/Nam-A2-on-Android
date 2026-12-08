# Driver USB audio dell'app

Driver USB Audio Class dell'app, sviluppato e provato a parte con una scheda simulata (520 controlli; base provata sul
Galaxy S24 con Tascam US-20x20 e Zoom H4n). La revisione per la compatibilità con altri telefoni e schede è descritta
in `docs/DECISIONI.md` §7w.

- `UsbAudioDevice`: driver USB Audio Class 1 e 2 sopra usbfs (niente root, niente sistema audio di Android).
- `AAudioHost`: il ciclo USB nel thread di una callback AAudio silenziosa, che Android mette in tempo reale.
- `UsbfsTransport`: le ioctl di usbfs sul file descriptor di `UsbDeviceConnection`.
- `CpuCores.h`: core del telefono e scelta di quelli veloci per il thread USB.

Nel motore: `AudioEngine::usbOpen` / `startUsb` / `onUsbAudio` (vedi `engine/AudioEngine.h`).
