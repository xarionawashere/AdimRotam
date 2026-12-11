# AdımRotam

<p align="center">
  <img src="assets/branding/adimrotam-icon.svg" alt="AdımRotam uygulama simgesi" width="160" />
</p>

<p align="center"><strong>Her adımda kendi rotan.</strong></p>

AdımRotam, günlük adım takibi ve yürüyüş oturumlarını tek bir sade Android deneyiminde birleştirmek için geliştirilen, **çevrimdışı ve yerel öncelikli** bir hareket günlüğüdür. Kişisel aktivite verileri için hesap, uygulama sunucusu, reklam profili veya bulut senkronizasyonu tasarlanmaz.

## Mevcut uygulama özellikleri

- **Gerçek adım sensörü entegrasyonu:** Cihazda varsa Android `TYPE_STEP_COUNTER`, yoksa `TYPE_STEP_DETECTOR` üzerinden sayım. Donanım ve Android izinleri cihaza göre değişir.
- **Arka plan takibi:** Kullanıcı açıkça etkinleştirdiğinde ön plan hizmeti ve devam eden bildirim kullanılır. Takip kapatıldığında sensör dinleyicisi durur.
- **Günlük hedef ve geçmiş:** Günlük adım hedefi, son 7 gün özeti ve yerel yürüyüş geçmişi.
- **Gelişim istatistikleri:** 7, 30 ve 90 günlük adım grafikleri; günlük ortalama, hedefe ulaşılan gün oranı, seçili dönemdeki yürüyüş mesafesi/süresi/yaklaşık kalorisi ve tüm zamanların kişisel adım rekoru.
- **Yürüyüş takibi:** Başlatma, duraklatma, devam ettirme ve bitirme; süre, adım, GPS noktası ve yaklaşık kalori özeti.
- **Etkileşimli rota görünümü:** Yerel GPS izini taşıma/yakınlaştırma, rota başlangıç/bitiş işaretleri ve Track Back için ters yönde gösterme.
- **Çevrimdışı harita paketleri:** Kullanıcının seçtiği raster MBTiles paketi uygulamanın özel alanına kopyalanır ve rota çevrimdışı gösterilebilir. Uygulama harita indirmez; paket kullanıcı tarafından sağlanmalıdır.
- **GPX aktarımı:** GPX dosyasını içe aktararak favori rota yapma ve yürüyüş/favori GPS izini GPX olarak dışa aktarma.
- **Favori rotalar:** Rotaları isimlendirerek kaydetme, açma ve silme.
- **Tempo ve irtifa analitiği:** GPS örneklerinden yaklaşık tempo grafiği, cihazın sağladığı irtifa profili ve pozitif irtifa kazanımı.
- **İsteğe bağlı nabız ve bölgeler:** Telefon gerçek bir `TYPE_HEART_RATE` sensörü sağlarsa ve kullanıcı BODY_SENSORS izni verirse nabız örnekleri yerelde tutulur. Aktif yürüyüşte ölçtüğün bpm değerini elle de ekleyebilirsin. Yaşa dayalı beş nabız bölgesi yaklaşık bir kestirimdir; tıbbi ölçüm değildir.
- **Yerel yedekleme / geri yükleme:** Günlük adımlar, yürüyüşler, GPS noktaları, favoriler ve tercihler JSON dosyasına aktarılabilir. Geri yükleme mevcut fitness kayıtlarının yerine geçer; önce ayrı bir yedek alınması önerilir. MBTiles dosyaları yedek dosyasına dahil değildir.
- **Paylaşım kartı:** Yürüyüş mesafesi, süre, adım ve yaklaşık kalori bilgilerini içeren PNG kartı Android paylaşım menüsünden gönderilebilir.
- **Otomatik yürüyüş algılama:** Kullanıcı açarsa ve adım takibi servisi çalışıyorsa, 2 dakika içinde en az 45 adım algılanması yürüyüş oturumunu başlatır. Bu basit eşik yanlış algılama yapabilir.
- **Ana ekran widget'ı:** Günlük adım sayısı, hedef ve ilerleme çubuğu. Servis yeni veri yayınladığında yenilenir; sistem ayrıca periyodik widget yenilemesi yapar.
- **Çevrimdışı sesli koçluk:** Cihazda yüklü ve ağ gerektirmeyen Türkçe TTS sesi varsa kilometre başına sesli bildirim verir. Böyle bir ses bulunmuyorsa çevrimiçi sese düşmek yerine sessiz kalır.
- **Açık/koyu tema:** Yüksek kontrast, büyük sayaçlar ve turkuaz/mavi vurgu renkleri.
- **Gizlilik:** Aktivite verileri cihazda tutulur; uygulama sunucusu, kullanıcı hesabı, reklam izleyicisi veya ağ istemcisi yoktur. Android sistem yedeklemesi kapalıdır; yedekleme kullanıcı tarafından ayrı dosyaya yapılır.

### Özellik sınırları

- **Akıllı saat/yüzük bağlantısı bu sürüm kapsamına dahil değildir.**
- Track Back şu anda kaydedilmiş GPS izini ters yönde görüntüler; adım adım navigasyon ve sesli dönüş talimatı değildir.
- Çevrimdışı harita için raster MBTiles dosyası gerekir. Vektör/PBF MBTiles işlenmez ve uygulama internetten harita indirmez. Kullanılan harita paketinin lisans ve atıf koşullarına uymak kullanıcı sorumluluğundadır.
- Nabız verisi desteklenen fiziksel sensör ve izin yoksa bulunmayacaktır; saatten veri alınmaz.
- GPS örnekleri seyrek veya hatalıysa tempo, mesafe ve irtifa grafikleri de eksik olabilir.

## Teknoloji ve mimari

- Kotlin ve Jetpack Compose / Material 3
- Android SDK API 36, minimum Android API 26
- Android `SensorManager`, `LocationManager`, isteğe bağlı nabız sensörü ve devam eden bildirim kullanan `StepTrackingService`
- `SQLiteOpenHelper` v2 ile günlük adımlar, yürüyüşler, GPS noktaları, favori rotalar ve nabız örnekleri
- GPX 1.1 codec'i, raster MBTiles dosyası, yerel JSON yedekleme, PNG paylaşım kartı, ana ekran widget'ı ve Android TextToSpeech
- Birim testleri: süre/mesafe, GPS sıçrama filtresi, rota ters çevirme, tempo, irtifa ve nabız bölgeleri.
- İstatistik ekranı: son 7/30/90 gün, günlük ortalama ve kişisel rekor
- GitHub Actions: birim testleri, Android lint, debug APK derlemesi ve indirilebilir artifact

**İnternet izni uygulama manifestinde tanımlı değildir.** Bu sürümde ağ istemcisi veya uzaktaki aktivite veri deposu yoktur. Harita paketleri yalnızca kullanıcının seçtiği yerel raster MBTiles dosyasından gelir.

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

## Sonraki iyileştirme alanları

- Gerçek telefonlarda ekran kapalı adım/GPS doğruluğu, üretici pil kısıtları ve farklı Android sürümlerinde kullanım testi.
- Track Back için gelecekte gerçek zamanlı yönlendirme ve sesli dönüş talimatlarının ayrı bir navigasyon özelliği olarak ele alınması.
- Vektör MBTiles desteği, harita paketleri için daha gelişmiş yönetim ve lisans/atıf akışı.
- Tempo yumuşatma, irtifa kalibrasyonu ve daha fazla erişilebilirlik/ büyük yazı testi.

Akıllı saat ve yüzük bağlantısı bu kapsamın dışındadır.

Özellikler cihaz simülatörü yanında gerçek telefon üzerinde de test edilmelidir. GPS kalitesi, sensör bulunabilirliği, pil kısıtlamaları ve saat bağlantıları gerçek cihaz davranışına bağlıdır.
