# OCRE — câmera log para Android

App de câmera para Android que grava vídeo em curvas **log** de 10 bits e **RAW** (CinemaDNG) usando a Camera2 direto, com controles manuais completos. Feito e testado no **Samsung Galaxy S23** (Android 13 ou mais novo).

## Modos
- **VÍDEO**: HEVC 10 bits. O sinal HLG10 da câmera é convertido na GPU, em ponto flutuante, para a curva log escolhida. Até 4K30 (o máximo que a Samsung libera para apps de terceiros), 50–160 Mb/s.
- **RAW**: sequência CinemaDNG de 12 ou 16 bits direto do sensor (4080×3060 no S23), com recortes UHD/16:9 e binning 2×2, mais áudio WAV.
- **LENTO**: 1080p a 120/240 fps, reproduzido a 24/30/60 fps. No S23 só funciona na lente principal, em 1×.

## Curvas log
OCRE Log (própria), S-Log3 (S-Gamut3 e .Cine), S-Log2, LogC3, LogC4, V-Log, Canon Log 3, F-Log, F-Log2, Log3G10, Blackmagic Film Gen 5, DaVinci Intermediate, D-Log, além de HLG e Rec.709.

No DaVinci Resolve, use um Color Space Transform com a curva e o gamut correspondentes, ou as LUTs que o app exporta em Ajustes › Armazenamento.

## Recursos
- Controles manuais de ISO, obturador, balanço de branco em Kelvin, foco e compensação de exposição; troca entre as lentes (ultra-angular, principal e tele).
- Redução de ruído e nitidez com interruptores próprios, desligados por padrão.
- Monitor: zebra, focus peaking, falsa cor e guias de enquadramento.
- Estimativa de taxa de dados e de tempo restante para cada formato RAW, no armazenamento interno ou num SSD USB-C.
- Seis temas visuais (Instrumento, Aurora, Monolito, Noturno, Analógico, Âmbar), com animações de mola, em retrato e paisagem.

## Compilar
Requisitos: JDK 17 e Android SDK (com NDK e CMake, para a parte nativa do RAW).

```bash
./gradlew assembleDebug
```

O APK fica em `app/build/outputs/apk/debug/app-debug.apk`. Para instalar com o aparelho conectado por USB:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Licença
Código sob a [licença MIT](LICENSE). As fontes incluídas têm licença própria (SIL OFL 1.1); veja [fonts/README.md](fonts/README.md).
