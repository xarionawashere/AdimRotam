# AdımRotam

<p align="center">
  <img src="assets/branding/adimrotam-icon.svg" alt="AdımRotam uygulama simgesi" width="160" />
</p>

<p align="center"><strong>Her adımda kendi rotan.</strong></p>

AdımRotam, günlük adım takibi ve yürüyüş oturumlarını tek bir sade Android deneyiminde birleştirmek için geliştirilen, **çevrimdışı ve yerel öncelikli** bir hareket günlüğüdür. Kişisel aktivite verileri için hesap, uygulama sunucusu, reklam profili veya bulut senkronizasyonu tasarlanmaz.

## Mevcut uygulama özellikleri

- **Gerçek adım sensörü entegrasyonu:** Cihazda varsa Android `TYPE_STEP_COUNTER`, yoksa `TYPE_STEP_DETECTOR` üzerinden sayım. Donanım ve Android izinleri cihazdan cihaza değişir.
- **Arka plan takibi:** Kullanıcı açıkça etkinleştirdiğinde ön plan hizmeti ve devam eden bildirim kullanılır. Takip kapatıldığında sensör dinleyicisi durur; kapalı dönemdeki adımlar daha sonra geriye dönük eklenmez.
- **Günlük hedef:** Başlangıç hedefi 8.000 adımdır. Hedef ayarlardan 500 adımlık artışlarla 1.000–60.000 aralığında değiştirilebilir.
- **Yürüyüş oturumu:** Başlat, duraklat, devam et ve bitir. Aktif süre, yürüyüş sırasında sensörün algıladığı adımlar ve kabul edilen GPS noktaları kaydedilir.
- **GPS rota örnekleri:** Yeterli doğrulukta konumlar yerel veritabanına kaydedilir. Düşük doğruluklu veya yürüme için gerçekçi olmayan GPS sıçramaları mesafe hesabına katılmaz.
- **Yerel geçmiş:** Tamamlanmış yürüyüşler tarih, süre, adım, yaklaşık kalori ve hesaplanabilen mesafe ile gösterilir.
- **Son 7 gün özeti:** Yerel günlük adım kayıtlarını ve hedef ilerlemesini gösterir.
- **Açık/koyu tema:** Büyük sayaçlar, yüksek kontrastlı metinler, yuvarlatılmış kartlar ve turkuaz/mavi vurgu renkleri.
- **Gizlilik:** Adımlar, oturumlar ve GPS noktaları cihazdaki SQLite veritabanında; günlük hedef ve hizmet durumu uygulama tercihlerinde saklanır. Android uygulama yedeklemesi kapatılmıştır.

### Sensör davranışı hakkında önemli notlar

- Donanım adım sayacı, sayım etkinleştirilmeden önce atılmış adımları güvenilir şekilde geriye dönük dağıtamaz. İlk sensör örneği referans alınır.
- Adım sayımı Android'in fiziksel aktivite iznine ve cihazda desteklenen donanıma bağlıdır.
- GPS izni verilmezse veya GPS sinyali alınamazsa yürüyüş oturumu süre/adım açısından devam edebilir; rota ve mesafe eksik ya da sıfır kalabilir.
- Kalori değeri şu an adım sayısına dayalı **yaklaşık** bir göstergedir; kişisel sağlık ölçümü değildir.
- Devam eden bildirim, takip hizmetinin açık olduğunu belirtir. Pil tasarrufu ve üreticiye özel arka plan kısıtlamaları cihaz davranışını etkileyebilir.

## Henüz uygulanmayan özellikler

Aşağıdaki başlıklar hedef kapsam içindedir ancak bu sürümde tamamlanmış özellik olarak sunulmaz:

- Çevrimdışı harita paketi, etkileşimli rota haritası ve ters rota (Track Back)
- GPX içe/dışa aktarma, favori rotalar ve ayrıntılı tempo grafikleri
- Bluetooth üzerinden Galaxy Watch/Ring veya diğer aksesuarlarla cihaz-özel veri alışverişi
- Nabız/SpO₂, nabız bölgeleri, irtifa profili ve gelişmiş egzersiz analitiği
- Dosyadan yerel yedekleme/geri yükleme ve paylaşım kartı
- Otomatik yürüyüş algılama, widget'lar ve çevrimdışı sesli koçluk

Özellikle saat/yüzük bağlantısı, genel Bluetooth taramasıyla otomatik olarak tüm üreticilerden sağlık verisi okuyamaz; desteklenen protokol veya üretici SDK'sı ve cihaz izinleri gerekir. Bu özellikler doğrulanmadan varmış gibi gösterilmez.

## Teknoloji ve mimari

- Kotlin ve Jetpack Compose / Material 3
- Android SDK API 36, minimum Android API 26
- Android `SensorManager`, `LocationManager` ve devam eden bildirim kullanan `StepTrackingService`
- `SQLiteOpenHelper` ile yerel veritabanı: günlük adımlar, yürüyüşler ve rota noktaları
- Birim testleri: hedef ilerlemesi, kalan adımlar, süre/mesafe formatı, kalori kestirimi ve GPS sıçrama filtresi
- GitHub Actions: birim testleri, Android lint, debug APK derlemesi ve indirilebilir artifact

**İnternet izni uygulama manifestinde tanımlı değildir.** Bu sürümde ağ istemcisi veya uzaktaki aktivite veri deposu yoktur. Gelecekte çevrimdışı harita verisi eklenecekse harita paketleri cihazda tutulmalı ve veri kaynağının lisans/atıf koşulları korunmalıdır.

## Derleme ve APK indirme

Her `main` güncellemesinde ve `main` dalına açılan pull request'lerde GitHub Actions aşağıdaki kontrolleri yapar:

```bash
./gradlew --no-daemon --stacktrace testDebugUnitTest lintDebug assembleDebug
```

1. Depodaki **Actions** sekmesini aç.
2. **Android CI and APK** iş akışının ilgili çalıştırmasını seç.
3. Başarılı çalıştırmanın **Artifacts** bölümünden `adimrotam-debug-apk-...` dosyasını indir.
4. ZIP içindeki `app-debug.apk` dosyası kurulabilir debug sürümüdür.

Artifact'ler 14 gün saklanır. İş akışı **Actions → Android CI and APK → Run workflow** üzerinden elle de başlatılabilir.

Yerel derleme için JDK 17 ve Android SDK API 36 gerekir:

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```

APK çıktısı: `app/build/outputs/apk/debug/app-debug.apk`

## Yol haritası

1. Temel sensör, yerel veri deposu ve gerçek yürüyüş oturumu
2. Oturum ayrıntısı, interaktif rota çizimi ve yerel GPX aktarımı
3. Daha zengin geçmiş/grafikler ve paylaşılabilir özet kartları
4. İzinli, protokolü doğrulanmış yerel aksesuar bağlantısı
5. Yerel dosya yedekleme/geri yükleme ve erişilebilirlik cilası

Özellikler cihaz simülatörü yanında gerçek telefon üzerinde de test edilmelidir. GPS kalitesi, sensör bulunabilirliği, pil kısıtlamaları ve saat bağlantıları gerçek cihaz davranışına bağlıdır.
