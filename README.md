# AdımRotam

<p align="center">
  <img src="assets/branding/adimrotam-icon.svg" alt="AdımRotam uygulama simgesi" width="160" />
</p>

<p align="center"><strong>Her adımda kendi rotan.</strong></p>

AdımRotam, günlük adımları ve yürüyüş rotalarını tek bir sade Android deneyiminde birleştirmeyi amaçlayan kişisel bir yürüyüş uygulamasıdır.

## Şu anki durum

İlk Android proje temeli eklendi: Jetpack Compose ile ana ekran taslağı, açık/koyu tema geçişi, günlük hedef arayüzü, boş durum ekranları, temel yardımcı işlevler ve birim testleri. Adım sensörü, GPS kaydı, harita ve yürüyüş geçmişi henüz uygulama özellikleri olarak etkin değildir.

## Tasarım

- Modern, premium ve sportif görünüm
- Lacivert zemin, turkuaz ve mavi vurgular
- Açık/koyu tema geçişi
- Telefonda rahat okunabilen kart tabanlı ana ekran

## Teknoloji

- Kotlin
- Jetpack Compose ve Material 3
- Gradle Wrapper
- Android Gradle Plugin
- GitHub Actions ile otomatik derleme ve APK artifact'i

## APK üretimi ve indirme

Her `main` dalı güncellemesinde GitHub Actions testleri, Android lint kontrolünü ve debug APK derlemesini çalıştırır.

1. Depoda **Actions** sekmesini aç.
2. **Android CI and APK** iş akışının son çalıştırmasını seç.
3. Çalıştırma sayfasındaki **Artifacts** bölümünden `adimrotam-debug-apk-...` dosyasını indir.
4. ZIP'i aç; içindeki `app-debug.apk` dosyası Android cihaza kurulabilir debug sürümüdür.

İş akışı, **Actions → Android CI and APK → Run workflow** üzerinden de elle başlatılabilir. Artifact'ler 14 gün saklanır. APK, GitHub Actions üzerinde üretilir; bilgisayarda yerel Android Studio kurulumu gerekmez.

## Yerel derleme

JDK 17 ve Android SDK API 36 gereklidir. Android SDK'da API 36 platformu kurulu olmalıdır.

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```

APK çıktısı: `app/build/outputs/apk/debug/app-debug.apk`

## Geliştirme sırası

1. Temel ekran ve derleme otomasyonu
2. Gerçek günlük adım sayımı ve hedef ayarları
3. GPS yürüyüş oturumu (başlat/duraklat/devam et/bitir)
4. OpenStreetMap tabanlı rota görünümü
5. Cihazda saklanan yürüyüş geçmişi ve özetler

Özellikler tamamlanmadan önce gerçek Android cihazında ayrıca test edilmelidir.
