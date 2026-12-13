# AdımRotam

<p align="center">
  <img src="assets/branding/adimrotam-icon.svg" alt="AdımRotam uygulama simgesi" width="140" />
</p>

<p align="center"><strong>Her adımda kendi rotan.</strong></p>

AdımRotam, Android'de günlük adımları ve yürüyüş oturumlarını **yerel ve çevrimdışı** takip etmeyi hedefler. Aktivite verileri cihazdaki SQLite veritabanında saklanır; uygulama sunucusu, hesap, reklam profili veya bulut senkronizasyonu yoktur.

## Özellik durum tablosu

Durumlar kaynak kodundaki mevcut davranışı anlatır; “Tamamlandı” ifadesi özelliğin her cihazda üretim ortamında doğrulandığı anlamına gelmez.

| Özellik | Durum | Mevcut davranış / sınır |
|---|---|---|
| Donanımsal adım sayımı | **Tamamlandı** | Android TYPE_STEP_COUNTER kullanılır; uygun değilse TYPE_STEP_DETECTOR yedek olarak kullanılır. Sensör cihazda bulunmalıdır. |
| Günlük adım hedefi ve haftalık görünüm | **Tamamlandı** | Yerel günlük kayıtlar ve son 7 gün hedef ilerlemesi. |
| 7/30/90 günlük istatistikler | **Tamamlandı** | Adım grafiği, ortalama, hedefe ulaşılan gün oranı, yürüyüş toplamları ve kişisel rekor. Gerçek cihaz kullanılabilirlik testi ayrıca gereklidir. |
| Arka plan adım takibi | **Kısmen uygulandı** | Kullanıcı tarafından başlatılan foreground service ve kalıcı bildirim. Üreticiye özgü pil kısıtlarında uzun süreli davranış test edilmelidir. |
| Yürüyüş başlat/duraklat/devam/bitir | **Tamamlandı** | Oturum yerel SQLite'a kaydedilir; GPS izni verilmezse konum mesafesi kaydedilemeyebilir. |
| Etkileşimli rota çizgisi | **Kısmen uygulandı** | Rota çizgisi, başlangıç/bitiş işaretleri, sürükleme ve yakınlaştırma. Bu bir harita navigasyon SDK'sı değildir. |
| Offline raster MBTiles | **Kısmen uygulandı** | Kullanıcının sağladığı raster .mbtiles paketi içe alınır. Vektör/PBF MBTiles desteklenmez; uygulama harita indirmez. |
| GPX 1.1 içe/dışa aktarma | **Kısmen uygulandı** | GPX rota noktaları okunur ve dışa aktarılır; bozuk/çok büyük dosyalar ve üreticiye özgü GPX varyantları gerçek dosyalarla test edilmelidir. |
| Favori rota kaydetme/silme | **Tamamlandı** | Rota noktaları yerel veritabanında saklanır. |
| Track Back | **Kısmen uygulandı** | Kaydedilmiş rota ters sırayla gösterilir. Canlı geri yönlendirme, adım adım talimat veya yön sapması uyarısı yoktur. |
| Tempo ve irtifa grafikleri | **Kısmen uygulandı** | GPS örneklerinden yaklaşık hesaplanır. Split/lap tablosu, filtreleme ve gerçek cihazlarla irtifa kalibrasyonu henüz yoktur. |
| Nabız örnekleri ve bölgeler | **Kısmen uygulandı** | Aktif yürüyüş sırasında kullanıcı ölçtüğü bpm değerini elle ekleyebilir; zon hesabı yaklaşık tahmindir. Donanımsal nabız sensörü entegrasyonu bu sürümde devre dışıdır ve BODY_SENSORS izni istenmez. |
| Yerel JSON yedekleme / geri yükleme | **Kısmen uygulandı** | Adım, yürüyüş, GPS ve favori kayıtları aktarılır; geri yükleme mevcut fitness kayıtlarını değiştirir. Harita paketleri yedeğe dahil değildir; uyumsuz/bozuk yedek senaryoları için daha fazla test gerekir. |
| PNG paylaşım kartı | **Tamamlandı** | Tamamlanmış yürüyüş özeti Android sistem paylaşım menüsünden paylaşılır. |
| Ana ekran adım widget'ı | **Kısmen uygulandı** | Adım/hedef ve ilerleme görünür; olay bazlı ve sistem periyodik yenilemesi vardır. Farklı launcher boyutları ve üreticilerde gerçek cihaz testi sürmelidir. |
| Otomatik yürüyüş algılama | **Kısmen uygulandı** | Adım takibi çalışırken 2 dakika içinde 45 adım eşiğiyle oturum başlatabilir. Basit eşik yanlış pozitif oluşturabilir; arka plan güvenilirliği test edilmelidir. |
| Çevrimdışı sesli koçluk | **Kısmen uygulandı** | Cihazda ağ gerektirmeyen Türkçe TTS sesi varsa kilometre başına konuşur; ses yoksa çevrimiçi sese düşmez ve sessiz kalır. |
| Wear OS akıllı saat entegrasyonu | **Kısmen uygulandı** | `shared` ve `wear` modülleri, Health Services pasif adım örneklerinin saatin yerel SQLite veritabanına kaydedilmesi, günlük hedef ekranı ve yeniden başlatma sonrası WorkManager ile kayıt yenileme eklendi. Telefonla senkronizasyon, yürüyüş kaydı, Tile ve Complication sonraki aşamalardadır; gerçek saat test edilmedi. |
| Akıllı yüzük entegrasyonu | **Yok** | Ayrı bir yüzük entegrasyonu uygulanmadı. |
| Canlı adım adım navigasyon | **Yok** | Track Back yalnızca kayıtlı rotanın ters çizimidir. |
| Vektör harita / çevrimiçi harita indirme | **Yok** | Offline/gizlilik yaklaşımı gereği ağdan harita indirme yapılmaz. |
| Splits/laps ve gelişmiş tempo analizi | **Yok** | Şimdilik örneklerden oluşturulan yaklaşık tempo grafiği bulunur. |

## Mimari

- **Kotlin, Jetpack Compose ve Material 3** arayüz.
- **SQLiteOpenHelper** ile cihazda yerel kayıt; saat kendi `adimrotam_wear.db` veritabanını kullanır.
- **Modüller:** `app` telefon UI/depolama, `shared` platform bağımsız senkron veri tipleri ve adım çakışma politikası, `wear` Wear OS uygulaması ve Health Services pasif adım toplama.
- **StepTrackingService** ile adım sensörü ve yürüyüş sırasında GPS kaydı.
- GPX codec'i, raster MBTiles deposu, rota analitiği, paylaşım kartı ve App Widget bileşenleri.
- Uygulamada INTERNET izni bulunmaz. Bu, gizlilik ve çevrimdışı çalışma hedefinin bir parçasıdır.
- Android SDK API 36, minimum API 26; JDK 17 ile derlenir.

## Gizlilik ve izinler

Adım ve konum izinleri ilişkili özellik kullanıcı tarafından açıldığında istenir. Konum izinleri yalnızca yürüyüş GPS izi için kullanılır. Aktivite verileri uygulamanın cihaz içindeki veritabanında saklanır. Android otomatik uygulama yedeklemesi kapalıdır; kullanıcının başlattığı JSON yedeği ayrı dosyaya yazılır.

Harita paketleri uygulama tarafından indirilmez. Yalnızca kullanıcının seçtiği raster MBTiles dosyası içe aktarılır. Dosyayı sağlayan harita verisinin lisans ve atıf şartlarına uyulmalıdır.

## Yol haritası

### Önce tamamlanacaklar
1. **Tamamlandı:** UI katmanları ui/home, ui/workout, ui/history, ui/route, ui/settings ve ui/navigation paketlerine ayrıldı; MainActivity giriş/izin/dosya eylemleriyle sınırlandırıldı.
2. **Kısmen tamamlandı:** FitnessRepository arayüzü eklendi ve UI ekranları bu arayüzü tüketiyor; LocalFitnessStore SQLite uygulaması olarak data/local altına taşınıp sorumluluk bölümleriyle belgelendi.
3. GPX ayrıştırma/yazma ve yedek geri yükleme için geçersiz, sınırda ve büyük girdileri test etmek.
4. Track Back çiziminin yakınlaştırma/boş durum davranışlarını ve paylaşım/widget yenilemesini gerçek cihazda doğrulamak.
5. İzin reddi, GPS kapalı, pause/resume ve ekran kapalı senaryoları için gerçek telefon test listesi.

### Sonraki aşamalar
1. Zengin yürüyüş ayrıntısı: tempo grafiği ile birlikte mesafe split/lap tablosu.
2. Track Back için rota ters çiziminden ayrı olarak gerçek yönlendirme desteğinin kapsamını değerlendirmek.
3. Yerel yedekleme/geri yüklemeyi daha kapsamlı şema doğrulaması, büyük dosya davranışı ve hata kurtarma testleriyle güçlendirmek.

Wear OS geliştirmesi ayrı PR aşamalarıyla ilerler: (1) modül ve yerel saat adım kaydı, (2) çift yönlü Data Layer senkronizasyonu ve çifte sayım koruması, (3) saatten yürüyüş/GPS/nabız, (4) Tile ve Complication, (5) çevrimdışı/izin/bağlantı sağlamlaştırması. Akıllı yüzük entegrasyonu bu kapsama dahil değildir. Telefon ve saat için INTERNET izni eklenmeyecektir.

## Derleme ve doğrulama

Yerel komut: ./gradlew --no-daemon --stacktrace testDebugUnitTest lintDebug assembleDebug

GitHub Actions bu üç kontrolü pull request ve main güncellemelerinde çalıştırır. Başarılı çalıştırmanın Artifacts bölümündeki adimrotam-debug-apk ZIP dosyası kurulabilir debug APK içerir. Debug APK üretim için release-imzalı paket değildir.

## Gerçek cihaz doğrulama listesi

- [ ] Adım takibi aç/kapat, ekranı kilitle ve farklı üreticilerin pil optimizasyonu davranışını gözlemle.
- [ ] Konum iznini reddet; yürüyüş süresi ve adım takibinin çökmeden çalıştığını doğrula.
- [ ] GPS kapalı/açıkken yürüyüş başlat, duraklat, devam et ve bitir; rota noktalarının/sürenin tutarlılığını kontrol et.
- [ ] Konumu yürüyüş sürerken kapatıp tekrar aç; hatalı GPS sıçramalarının mesafeyi şişirmediğini doğrula.
- [ ] Bozuk GPX, iki noktalı minimum GPX, eksik irtifa/zaman, büyük dosya ve farklı üretici GPX örnekleriyle içe/dışa aktarımı dene.
- [ ] Harita paketi yok, boş paket, geçersiz MBTiles ve büyük raster pakette rota ekranının doğru boş/hata davranışını gösterdiğini doğrula.
- [ ] Widget'ı farklı launcher boyutlarında ekle, günlük hedefi değiştir ve adım kaydının güncellenmesini gözlemle.
- [ ] Paylaşım kartını en az iki Android paylaşım hedefiyle aç; uygulama dışı paylaşımın çalıştığını doğrula.
- [ ] Yedek dışa aktar/geri yükle, yanlış dosya seç, aktif takip sırasında geri yükleme girişimini ve bozuk JSON'u kontrol et.
- [ ] Cihazda çevrimdışı Türkçe TTS olmadığında ağ isteği olmadan sessiz kalındığını doğrula.
- [ ] Wear OS emülatöründe Health Services sentetik adım verisiyle ekranı, günlük hedefi ve ambient görünümünü doğrula.
- [ ] Gerçek Wear OS saatte etkinlik tanıma izni reddi, desteklenmeyen Health Services, saat kapalı/şarjda ve ekran ambient senaryolarını dene.
- [ ] Gerçek Wear OS saati yeniden başlat; uygulamayı elle açmadan WorkManager'ın Health Services pasif adım kaydını yeniden kurduğunu doğrula.
- [ ] Saat-telefon eşleşmesiyle çevrimdışı Data Layer aktarımını, telefonu kapalıyken saat verisinin korunmasını ve yeniden bağlantıdan sonra yinelenmeyen kayıtları doğrula.
- [ ] Telefon ve saat aynı zaman aralığında adım sayarken saat takılı/takılı değil senaryolarında günlük toplamın ikiye katlanmadığını gerçek cihazda doğrula.


## Wear OS ile anlık yerel eşitleme (Stage 2)

Telefon ve saat arasında günlük adım aralıkları ve günlük hedef, Wearable Data Layer üzerinden acil öncelikli DataItem güncellemeleriyle aktarılır. Kayıtlar her iki cihazda da yerel SQLite veritabanında tutulur; sabit örnek kimlikleri aynı aralığın tekrar teslim edilmesini engeller. Çakışan aralıklar ortak modüldeki birleştirme kuralıyla hesaplanır. Hedef değişikliklerinde son güncelleme zaman damgası kullanılır. Bağlantı yokken kaynak yerel kayıt silinmez; Data Layer güncellemeleri bağlantı geri geldiğinde aktarabilir.

**Doğrulama durumu:** CI derleme/test sonuçları otomatik kontrol edilir. Fiziksel telefon + Wear OS saat eşleştirmesi bu CI ile kanıtlanamaz.

**Cihaz kabul kontrol listesi:**
- [ ] Saatte yürüyüş yap; telefonun Bugün ekranındaki adım sayısı kısa gecikmeyle artsın.
- [ ] Günlük hedefi saatten değiştir; telefona, telefondan değiştir; saate yansısın.
- [ ] Bağlantıyı kes; cihazlar yerel kayıt tutmaya devam etsin. Yeniden bağlanınca veriler eşitlensin.
- [ ] İki cihazda adım sayımı aynı anda açıkken toplamın gereksiz biçimde iki katına çıkmadığını kontrol et.
