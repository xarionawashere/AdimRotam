# AdımRotam

<p align="center">
  <img src="assets/branding/adimrotam-icon.svg" alt="AdımRotam uygulama simgesi" width="132" />
</p>

<p align="center"><strong>Her adımda kendi rotan.</strong></p>

AdımRotam; günlük adımları ve yürüyüş oturumlarını takip etmek, GPS ile kaydedilen rotaları incelemek ve temel hareket istatistiklerini görüntülemek için geliştirilen, yerel öncelikli bir Android uygulamasıdır. Eşleştirilmiş telefon ve Wear OS saati günlük hedefi iki yönde eşitler; otomatik yürüyüş algılama, sesli koçluk ve profil yaşı ayarları cihaz başına yereldir. Aktif yürüyüşün adım, süre, mesafe ve temel kontrol durumu da cihazlar arasında paylaşılır.

> **Proje durumu:** Kaynak kodundaki mevcut özellikler ve sınırlar aşağıda açıkça ayrılmıştır. Derlenebilir olması, tüm cihazlarda üretim kalitesinde doğrulandığı veya sağlık ölçümü için kullanılabileceği anlamına gelmez.

## İçindekiler

- [Öne çıkan özellikler](#öne-çıkan-özellikler)
- [Özellik durumları](#özellik-durumları)
- [Mimari ve veri akışı](#mimari-ve-veri-akışı)
- [Gizlilik ve izinler](#gizlilik-ve-izinler)
- [Gereksinimler ve derleme](#gereksinimler-ve-derleme)
- [Test ve APK çıktıları](#test-ve-apk-çıktıları)
- [Bilinen sınırlar ve sonraki işler](#bilinen-sınırlar-ve-sonraki-işler)

## Öne çıkan özellikler

- Telefonun donanımsal adım sayacı, günlük hedef, haftalık görünüm ve 7/30/90 günlük istatistikler.
- Yürüyüş oturumunu başlatma, duraklatma, devam ettirme ve bitirme; GPS izni varsa rota noktalarını kaydetme.
- Rota çizimi, Track Back görünümü, GPX içe/dışa aktarma, favori rotalar ve raster MBTiles paketlerini cihazdan içe aktarma.
- Tempo ve irtifa grafikleri, kullanıcı tarafından girilen nabız örnekleri ve tahmini antrenman bölgeleri.
- Yerel JSON yedeği/geri yükleme, yürüyüş paylaşım kartı ve ana ekran adım widget'ı.
- Wear OS tarafında Health Services ile yerel adım kaydı, günlük hedefin çift yönlü eşitlemesi, günlük adım snapshot'ı, canlı yürüyüş özeti ve beş sayfalı koyu arayüz.
- Telefonda saat durumu ekranı: son durum raporu, pil/şarj bilgisi, model/sürüm, senkronizasyon ve uygulama düzeyinde PING/PONG yanıt süresi.

## Özellik durumları

Durumlar uygulama kaynak koduna göre verilmiştir. **Uygulandı**, temel kod yolunun mevcut olduğunu; **Kısmen uygulandı**, özellik kapsamının veya sağlamlaştırma/test çalışmalarının eksik olduğunu belirtir. Gerçek telefon ve saat testleri CI tarafından otomatik olarak yapılamaz.

| Alan | Özellik | Durum | Mevcut kapsam ve sınır |
|---|---|---|---|
| Telefon | Donanımsal adım sayımı | **Uygulandı** | Android `TYPE_STEP_COUNTER` kullanılır; uygun olmadığında `TYPE_STEP_DETECTOR` yedeği bulunur. Sonuç cihaz sensörüne ve izinlere bağlıdır. |
| Telefon | Günlük hedef ve haftalık görünüm | **Uygulandı** | Hedef varsayılan olarak 8.000 adımdır; kullanıcı değiştirebilir. Son 7 günün özeti gösterilir. |
| Telefon | İstatistikler | **Uygulandı** | Son 7, 30 ve 90 gün için toplam, ortalama, hedef başarısı ve kişisel adım rekoru. |
| Telefon | Arka plan adım takibi | **Kısmen uygulandı** | Foreground service ve kalıcı bildirim kullanılır. Pil optimizasyonu ve servis davranışı üreticiye göre değişebilir. |
| Telefon | Yürüyüş oturumları | **Kısmen uygulandı** | Başlatma/duraklatma/devam/bitirme yereldir. Kümülatif sensör aralığı oturum başlangıcı veya devam ettirme sınırını kesiyorsa o aralık oturum adımına yazılmaz; gecikmiş GPS noktaları aktif bölüm başlangıcından önceyse reddedilir. Gerçek sensör ve GPS akışı fiziksel cihazda doğrulanmalıdır. |
| Telefon | GPS rota kaydı | **Kısmen uygulandı** | Yürüyüş sırasında izin ve konum sağlayıcısı uygunsa GPS noktaları kaydedilir. GPS olmadan oturumun süresi ve adımları yine takip edilebilir; rota/mesafe eksik kalabilir. |
| Telefon | Rota ekranı | **Uygulandı** | Kaydedilen rotanın noktaları otomatik görünüme sığdırılır; sürükleme/yakınlaştırma ve tek dokunuşla tekrar sığdırma vardır. Boş veya tek noktalı rotaya açıklayıcı durum gösterilir. Adım adım navigasyon servisi değildir. |
| Telefon | Çevrimdışı harita paketi | **Kısmen uygulandı** | Kullanıcının seçtiği raster `.mbtiles` dosyası içe alınır ve cihazda saklanır. Vektör/PBF MBTiles desteği veya harita indirme servisi yoktur. |
| Telefon | GPX içe/dışa aktarma | **Uygulandı** | Track, route veya (yalnızca bunlarda en az iki geçerli nokta yoksa) waypoint dizisi içe aktarılır; dışa aktarma GPX 1.1 üretir. Giriş 20 MiB ve toplam 100.000 nokta ile sınırlıdır; geçersiz/bozuk dosya kullanıcıya hata olarak döner. Farklı üreticilerle gerçek cihaz doğrulaması ayrıca sürer. |
| Telefon | Favori rotalar | **Uygulandı** | Kaydedilen veya içe aktarılan rotalar yerelde saklanabilir, açılabilir ve silinebilir. |
| Telefon | Track Back | **Kısmen uygulandı** | Kayıtlı rota ters sırayla gösterilir. Canlı geri yönlendirme, dönüş talimatları ve rota dışına çıkma uyarısı yoktur. |
| Telefon | Tempo ve irtifa | **Kısmen uygulandı** | Kabul edilen GPS noktalarından hesaplanır. Veri azsa grafikler eksik olabilir; irtifa cihazın sağladığı örneklere bağlıdır. Split/lap tablosu yoktur. |
| Telefon | Nabız ve bölgeler | **Kısmen uygulandı** | BPM değeri kullanıcı tarafından elle girilir; nabız bölgeleri yaşa dayalı tahmini maksimum nabız üzerinden hesaplanır. Otomatik nabız sensörü entegrasyonu yoktur. |
| Telefon | JSON yedeği | **Uygulandı** | Yedek biçimi, tablolar, alan adları, veri türleri, kayıt sayısı ve boyut restore öncesi doğrulanır. Veritabanı değişimi tek transaction içinde yapılır; bozuk yedek başarısız olursa mevcut veriler korunur. Yedek en fazla 16 Mi karakter/200.000 kayıt kabul eder; MBTiles ve senkron adım örnekleri dahil değildir. Restore edilen telefon hedefi saat ile yeniden eşitlenir. |
| Telefon | Paylaşım kartı | **Uygulandı** | Tamamlanan yürüyüş için PNG özet üretilir ve Android paylaşım menüsü açılır. |
| Telefon | Ana ekran widget'ı | **Kısmen uygulandı** | Adım sayısı, hedef ve ilerleme gösterilir; hedef değişince widget hemen yenilenir. Yerel veri okunamazsa çökme yerine açıklayıcı durum gösterilir. Farklı launcher boyutları ve üretici davranışları gerçek cihazlarda sınanmalıdır. |
| Telefon | Otomatik yürüyüş algılama | **Kısmen uygulandı** | Adım takip hizmeti çalışırken 2 dakika içinde en az 45 adım görülmesi oturum başlatabilir. Eşik tabanlıdır ve yanlış pozitif üretebilir. |
| Telefon | Çevrimdışı sesli koçluk | **Kısmen uygulandı** | Kilometre başına konuşma için cihazda ağ gerektirmeyen Türkçe TTS sesi bulunmalıdır. Böyle bir ses yoksa çevrimiçi sese geçilmez. |
| Telefon + saat | Adım, günlük hedef ve yürüyüş senkronizasyonu | **CI doğrulandı; cihaz testi bekliyor** | `/adimrotam/step_sample/{id}` gerçek adım aralıklarını urgent DataItem olarak taşır; gönderici örneği yerel outbox'ta tutar ve alıcı örneği SQLite'a ekledikten veya yinelenen olduğunu doğruladıktan sonra `/adimrotam/step_ack/{id}` ile ACK döner. Örnek kimliğiyle tekrarlar ayıklanır. `StepSampleMerger` örtüşen telefon/saat aralıklarını birleştirir; `/adimrotam/step_summary/{phone,watch}` günlük snapshot'ı yalnızca geri dönüş sağlar. `/adimrotam/daily_goal` hedef LWW kaydı, `/adimrotam/walk_state` en güncel yürüyüş durumu, `/adimrotam/cmd/{id}` + MessageClient komut teslimatı ve `/adimrotam/ack/{id}` komut onayı, `/adimrotam/link/{phone,watch}` ve PING/PONG bağlantı durumu için kullanılır. CI başarısı fiziksel senkronu kanıtlamaz. |
| Telefon | Saat durumu ekranı | **Kısmen uygulandı** | Son durum raporunun yaşı 5 dakikayı aşarsa eski olarak gösterilir. Yenileme PING/PONG kontrolünü ve saatte saklanan örneklerin tekrar gönderilmesini ister. “Son aktarım”, adım örneği/alıştırma özeti gerçekten eklendiğinde veya hedef değişikliği uygulandığında güncellenir; salt PING ya da yinelenen kayıt aktarım zamanı gibi gösterilmez. Pil, hedef alanları ve kopma/yeniden bağlanma davranışı gerçek cihaz testi gerektirir. |
| Wear OS | Pasif adım toplama | **Kısmen uygulandı** | Health Services kullanılır; saat desteği, etkinlik tanıma izni ve sistem servisinin çalışması gerekir. Destek/izin hataları durum olarak kaydedilir. |
| Wear OS | Beş sayfalı arayüz | **Uygulandı** | Adımlar, Aktif Yürüyüş, Bugün, Saat Durumu ve Günlük Hedef sayfaları; koyu tema, hedef halkası ve AdımRotam vektör logosu. Farklı ekranlarda kullanılabilirlik testi gerekir. |
| Wear OS | Saatte yürüyüş oturumu | **Kısmen uygulandı** | Health Services ExerciseClient ve foreground service ile adım, süre ve mesafe oturum boyunca izlenir; GPS izni varsa GPS, yoksa adım tabanlı mesafe kullanılır. Canlı özet telefona aktarılır; biten kayıt kalıcı kuyrukta ACK bekler. Saatte rota noktaları saklanmaz. Gerçek cihazda ekran kapalı/ambient, GPS, kopma ve tekrar bağlantı davranışı sınanmalıdır. |

### Bu sürümde bulunmayanlar

- Otomatik donanımsal nabız ölçümü veya tıbbi ölçüm işlevleri.
- Wear OS üzerinde GPS yürüyüş izi kaydı ve telefona tam rota/oturum senkronizasyonu.
- Canlı adım adım navigasyon; Track Back yalnızca kaydedilmiş rotayı ters çizer.
- Vektör harita desteği ve uygulama içinden internet üzerinden harita indirme.
- Akıllı yüzük entegrasyonu, Wear OS Tile ve Complication bileşenleri.

## Mimari ve veri akışı

Proje üç Gradle modülüne ayrılmıştır:

| Modül | Sorumluluk |
|---|---|
| `app` | Telefon arayüzü, adım takip servisi, yürüyüş/GPS kaydı, yerel veritabanı, rota araçları, widget, yedekleme ve saat durumu ekranı. |
| `shared` | Telefon ve saatin kullandığı adım örneği modeli, senkronizasyon yolları/veri anahtarları ve çakışan adım aralıklarını birleştirme kuralı. |
| `wear` | Wear OS arayüzü, Health Services pasif adım dinleyicisi ve aktif ExerciseClient yürüyüş kaydedicisi, saat veritabanı, saat yürüyüş oturumu ve durum raporlayıcısı. |

**Temel bileşenler**

- Kotlin, Jetpack Compose ve Material 3; saat ekranında Wear Compose Material 3.
- Android uygulamasında `SQLiteOpenHelper` tabanlı yerel saklama; `FitnessRepository` arayüzü UI ile veri saklama katmanını ayırır.
- `StepTrackingService`, telefon adım sensörünü ve yürüyüş sırasında izin verilmişse konum güncellemelerini yönetir.
- Saatin adım örnekleri Health Services üzerinden gelir; saat kendi `adimrotam_wear.db` veritabanında kayıt tutar.
- `GpxFileCodec`, `OfflineMapRepository`, `RouteAnalytics`, `ShareCardGenerator` ve `StepWidgetProvider` birbirinden ayrılmış görevler yürütür.

**Telefon-saat senkronizasyonu — yeni sade protokol**

1. `shared/sync/SyncProtocol.kt` iki uygulamanın kullandığı path ve alan adlarını tanımlar. İki uç da aynı applicationId `com.xarionawashere.adimrotam` değerini kullanır. İmza kimliğinin aynı olması yine de yüklenen iki APK sertifikasıyla kontrol edilmelidir.
2. Günlük hedef, tek urgent DataItem `/adimrotam/daily_goal` kaydında LWW revision ile gönderilir. Alınan hedef tekrar geri yayımlanmaz; yalnızca daha yeni yerel hedef bulunursa uzlaştırma yapılır.
3. Telefon ve saat kendi adım aralıklarını yerel olarak kaydeder. Her `StepSampleWindow`, kararlı ID'siyle `/adimrotam/step_sample/{id}` yolundan urgent DataItem olarak aktarılır. Gönderen, örneği SharedPreferences outbox'ında saklar; aynı ID ile yeniden dener ve ACK gelene kadar bekleyen örneği silmez. Her aktarım denemesinde `ts` yenilenerek başarısız alıcı işleminin tekrar bildirilebilmesi sağlanır.
4. Alıcı örneği yerel SQLite'a ekler; aynı ID daha önce kaydedilmişse kopya oluşturmaz. Yalnızca kalıcı ekleme veya mevcut kayıt doğrulandıktan sonra `/adimrotam/step_ack/{id}` üzerinden uygulama ACK'i yollar. Gönderen ACK'yi işleyince bekleyen kaydı temizler ve örnek DataItem'ını siler. Bağlantı geri geldiğinde bekleyen örnekler yeniden kuyruğa alınır.
5. Telefon ve saatte saklanan aralıklar `StepSampleMerger` ile örtüşme kontrollü biçimde birleştirilir. `/adimrotam/step_summary/{phone,watch}` üzerindeki günlük snapshot'lar, interval teslimi gecikirse geri dönüş sağlar; bunlar ana veri aktarımının yerine geçmez. Aynı günlük snapshot yeniden teslim edilirse revision ve gün anahtarıyla ayırt edilir.
6. Aktif yürüyüşün ölçümleri tek `/adimrotam/walk_state` snapshot'ında tutulur. Hızlı güncellemeler bellekte coalesce edilir; en güncel kayıt urgent DataItem'a yazılır. Health Services ve telefon GPS/fitness özellikleri kendi cihazlarında yerel çalışmaya devam eder.
7. `START/PAUSE/RESUME/FINISH` komutlarında tekil `commandId` vardır. Hızlı teslim MessageClient üzerinden, süreç kapandığında bulunabilmesi için kalıcı DataItem ise `/adimrotam/cmd/{id}` yolundan yapılır. Uygulama, aynı kimliği tekrar aldığında önceden işlenmiş sonucu kullanır. Alıcı `/adimrotam/ack/{id}` urgent DataItem'ı ve `/adimrotam/ack` mesajını döndürür; gönderen ACK alınana kadar komutu beklemede tutar.
8. `/adimrotam/link/phone` ve `/adimrotam/link/watch` anlık link durumunu, `/adimrotam/link/ping` ve `/adimrotam/link/pong` ise uygulama düzeyinde yanıt süresini taşır. Bağlantı yoksa veriler cihazın yerel kaydında kalır; uygulama tekrar açıldığında bekleyen örnekler/komutlar ve güncel durum yeniden denenir.

Bu protokol ağ servisi veya kullanıcı hesabı eklemez. Eski SQLite interval/outbox tabloları geçmiş sürümlerden geçiş için kapatılabilir; güncel adım aktarım kuyruğu yerel SharedPreferences'ta tutulur ve örnek ACK alınana kadar kalır.

Health Services bu uygulama yolunda on-body bilgisini sağlamadığından, bilekte olma durumu çoğunlukla **bilinmiyor** kalır. Arayüz mevcut olmayan değerleri kesin bilgi gibi göstermemelidir.

## Gizlilik ve izinler

- Telefon ve Wear OS kaynak manifestlerinde `android.permission.INTERNET` izni bulunmaz; CI bu kuralı kontrol eder.
- Uygulamada uygulamaya ait sunucu, hesap sistemi, reklam takibi veya bulut veri tabanı yoktur.
- Fitness ve rota kayıtları her cihazda yerel tutulur. Adım örnekleri, ortak tercihler ve canlı yürüyüş özetleri Android/Google Play Services Wearable Data Layer ile eşitlenir; uygulama fiziksel aktarımın her durumda doğrudan Bluetooth olduğunu garanti etmez. İşletim sistemi izinleri, pil/şarj durumu ve Health Services erişilebilirliği cihaza özgüdür; ortak tercih olarak kopyalanmaz.
- Android otomatik yedeklemesi kapalıdır. Yedek yalnızca kullanıcının başlattığı JSON dışa aktarma işlemiyle oluşturulur. Harita paketleri yedeğe dahil değildir.
- Telefon tarafında aktivite tanıma, konum, foreground service ve bildirim izinleri ilgili özellikler kullanıldığında gerekir. Konum izni olmadan GPS rotası kaydedilemez.
- Saat tarafında aktivite tanıma izni ve Health Services desteği gerekir. Bu sürümde nabız okumak için `BODY_SENSORS` izni istenmez.
- Uygulama tıbbi cihaz değildir. Kalori, mesafe, tempo ve nabız bölgeleri bazı noktalarda tahmindir; sağlık kararı vermek için kullanılmamalıdır.

## Gereksinimler ve derleme

| Hedef | Yapılandırma |
|---|---|
| Telefon | Android min API 26, target API 36 |
| Wear OS | Android min API 30, target API 36; Health Services destekleyen saat gerekir |
| Java | JDK 17 |
| Android SDK | API 36 ve Build Tools 36.0.0 |
| Uygulama sürümü | `0.2.1` (`versionCode` 3) |

Depoyu klonladıktan ve Android SDK/JDK ortamını hazırladıktan sonra proje kökünde şu komutu çalıştır:

`./gradlew --no-daemon --stacktrace testDebugUnitTest lintDebug assembleDebug :wear:assembleDebug`

Başlıca kaynak dizinleri:

- Telefon UI: `app/src/main/java/com/xarionawashere/adimrotam/ui/`
- Yerel veri ve repository: `app/src/main/java/com/xarionawashere/adimrotam/data/`
- Domain hesaplamaları ve rota analizi: `app/src/main/java/com/xarionawashere/adimrotam/domain/`
- Paylaşılan senkronizasyon modeli: `shared/src/main/java/`
- Wear OS uygulaması: `wear/src/main/java/`
- Marka simgesi: `assets/branding/adimrotam-icon.svg`

## Test ve APK çıktıları

GitHub Actions iş akışı birim testlerini, Android lint kontrolünü, telefon ve Wear OS release APK derlemesini ve iki APK'nın aynı sertifikayla imzalandığını doğrular. Ayrıca telefon ve saat manifestlerinde internet izni olmadığını kontrol eder.

### APK'yı mevcut uygulamanın üzerine yükleyebilmek

Android, aynı paket adına sahip bir uygulamanın üzerine güncelleme kurarken aynı imza sertifikasını ister. Önceki CI akışı her çalıştırmada otomatik oluşturulan debug anahtarını kullandığı için ardışık APK'lar farklı imzalarla çıkabiliyordu. Bu durumda Android mevcut paketle çakışma hatası verir.

CI'da kalıcı imza kullanmak için GitHub deposunun **Settings → Secrets and variables → Actions** bölümünde tek bir repository secret tanımlanmalıdır:

- `ADIMROTAM_SIGNING_BUNDLE_BASE64`: JSON nesnesinin Base64 kodlanmış biçimi. JSON içinde `keystoreBase64`, `storePassword`, `keyAlias` ve `keyPassword` alanları bulunmalıdır; `keystoreBase64` alanı keystore dosyasının kendi Base64 içeriğidir.

Aynı keystore hem telefon hem Wear OS release APK'sını imzalar; CI ayrıca iki APK'nın sertifika SHA-256 değerlerinin eşleşmesini kontrol eder. Secret eksikse bu workflow, test/lint/derleme aşamasına geçmeden imzalama adımında başarısız olur. Debug yapılandırması için aynı alanlar Gradle özelliklerine ayrıca verilebilir, fakat bu workflow kalıcı secret olmadan APK artifact'i üretmez. Secret değeri veya keystore parolaları loglara yazılmamalıdır.

**Önemli geçiş sınırı:** Mevcut telefondaki uygulama, artık elimizde olmayan önceki bir CI anahtarıyla imzalandıysa yeni bir anahtar onu güncelleyemez. Mevcut kurulumu imzalayan orijinal keystore bulunursa aynı anahtarla devam edilebilir. Bulunamıyorsa Android'in imza doğrulaması nedeniyle bir defaya mahsus kaldırıp yeniden kurmak gerekir. Kaldırmadan önce veri kaybını önlemek için uygulamanın yerel JSON yedeğini dışa aktarın. Bu geçişten sonra kalıcı keystore ile üretilen APK'lar aynı imzayla güncellenebilir.

- Telefon APK çıktısı: `app/build/outputs/apk/release/app-release.apk`
- Wear OS APK çıktısı: `wear/build/outputs/apk/release/wear-release.apk`

Başarılı Actions çalıştırmasından sonra iki release APK'sı Actions **Artifacts** bölümünde 14 gün saklanır; workflow her ikisini aynı kalıcı keystore ile imzalamış olduğunu kontrol eder. Saat APK'sı uyumlu Wear OS cihazına kurulmalıdır. Release derlemesi imza secret'ı bulunmadığında bilerek başarısız olur.

Mevcut birim testleri; adım hedefi/ilerleme hesapları, ham adım sayacı farkları ve gün değişimi, yerel ham adım aralığı birleştirme politikası, GPS sıçrama filtresi, rota/tempo/irtifa analizi, nabız bölgesi doğrulaması, yerel adım aralığı birleştirmesi, oturum sınırını kesen adım aralıklarının çıkarılması, gecikmiş GPS noktalarının reddi, paylaşılan yürüyüş özeti doğrulaması, günlük snapshot birleştirme/revision politikası ve yerel yedek dosyası boyut sınırını kapsar. GPX XML ayrıştırması Android platform parser'ına bağlıdır; farklı sağlayıcılardan dosyalar gerçek cihaz kontrol listesinde ayrıca sınanmalıdır. CI gerçek donanım davranışını doğrulayamaz.

## Bilinen sınırlar ve sonraki işler

1. **Gerçek cihaz doğrulaması:** Farklı telefon üreticilerinde ekran kapalıyken takip, pil optimizasyonu, GPS kaybı ve izin reddi senaryoları; eşleştirilmiş gerçek Wear OS saatinde Health Services, bağlantı kesilmesi ve yeniden eşitleme.
2. **Dosya sağlamlaştırması:** Bozuk/büyük GPX dosyaları, hatalı JSON yedeği ve geri yükleme sırasında hata kurtarma için daha fazla sınır testi.
3. **Senkronizasyon doğrulaması:** Yeni path'lerde günlük snapshot, hedef LWW, komut/ACK, link heartbeat ve kopma/yeniden bağlanma davranışı gerçek telefon + Wear OS saati üzerinde hâlâ çalıştırılmalıdır. Fiziksel test yapılmadan 100 adımın telefona doğru yansıdığı, komutların uygulanması veya imza sertifikalarının eşleştiği iddia edilmez.
4. **Rota analizi:** Tempo grafiğini tamamlayacak split/lap özeti ve rotalar için daha kapsamlı doğrulama.
5. **Dağıtım:** Release imzalama ve yayın paketleme bu depodaki debug APK CI akışına dahil değildir.

### Gerçek cihaz kontrol listesi

- [ ] Telefon adım sayımını başlat/kapat; ekran kilidi, uygulamadan çıkış ve pil optimizasyonu açık/kapalı durumlarında arka plan davranışını karşılaştır.
- [ ] Etkinlik tanıma iznini reddet ve sonradan ver; adım takibi durumunun doğru açıklandığını ve izin geri verilince takip hizmetinin toparlandığını kontrol et.
- [ ] Konum iznini reddederek veya GPS'i kapatarak yürüyüşün çökmeden devam ettiğini; GPS geri açıldığında yeni rota noktalarının gelmesini doğrula.
- [ ] Uygulama sürecini sistemden sonlandırıp yeniden aç; kayıt/servis durumu tutarlı mı ve çift takip oluşuyor mu kontrol et.
- [ ] Track Back'i en az iki noktası olan rota, tek nokta ve boş rota ile dene; ters yön işaretlerini, sığdırmayı ve rota seçince eski yakınlaştırmanın taşınmadığını kontrol et.
- [ ] Yürüyüşü başlat, duraklat, devam ettir ve bitir; oturum öncesinde/sonrasında atılan adımların ve duraklatma sırasında atılan adımların oturum toplamına girmediğini doğrula. GPS sağlayıcısı eski bir nokta teslim ederse rota mesafesine eklenmediğini de kontrol et.
- [ ] GPX sınırlarını gerçek cihazda doğrula: bozuk dosya reddedilsin, 20 MiB ve 100.000 nokta üstü dosya açık hata versin; track/route/waypoint önceliği beklenen rotayı oluştursun.
- [ ] JSON yedeği için geçerli, bozuk, eksik tablo/alan, tekrar eden ID, aşırı kayıt ve 50 MiB üstü dosyayı dene; başarısız restore sonrasında eski kayıtların korunduğunu kontrol et.
- [ ] Widget'ı farklı boyutlarda ve en az iki launcher'da ekle; hedef değişikliğinin anında yansıdığını ve yerel veri okunamadığında widget'ın hata durumu gösterdiğini doğrula.
- [ ] Wear OS'ta etkinlik tanıma izni, Health Services desteği, yeniden başlatma ve ambient ekran durumlarını dene.
- [ ] Saatte bir yürüyüş başlat, duraklat/devam ettir ve bitir; özetin telefondaki geçmişe yalnızca bir kez eklendiğini, adım/süre/kalorinin eşleştiğini ve saat GPS rotası kaydetmediği için mesafenin uydurulmadığını doğrula.
- [ ] Saat yürüyüşünü telefon bağlantısı kapalıyken bitir; bağlantıyı geri getir ve yerel outbox kaydının telefona ulaştığını doğrula. Aynı bağlantı/replay işlemini tekrar et ve geçmişte kopya kayıt oluşmadığını kontrol et.
- [ ] Telefon hedefini değiştir, ardından saat hedefini ayrı olarak değiştir; her iki yönün de aynı değere uzlaştığını ve eski çevrimdışı hedefin yeni hedefi ezmediğini kontrol et. 100.000 adım hedef sınırının iki cihazda da aynı uygulandığını da doğrula.
- [ ] İki cihazda adım sayımı aynı anda çalışırken günlük toplamın iki katına çıkmadığını; aynı aralıkta saat örneğinin öncelikli olduğunu ve telefon örneğinin yalnızca boş zaman aralıklarını doldurduğunu dene.
- [ ] Senkron testinde telefon ve Wear OS APK'larını aynı GitHub Actions run'ından kur; farklı run'lardan gelen APK'ları karıştırma.
- [ ] Telefon ve saatten ayrı ayrı adım saydır; `STEP_SAMPLE_PUBLISHED`, karşı cihazdaki `*_STEP_SAMPLE_APPLIED` ve `STEP_SAMPLE_ACK accepted=true` günlüklerini ID bazında eşleştir.
- [ ] Aynı aralık tekrar gönderildiğinde iki cihazda da günlük toplam artışının ikinci kez uygulanmadığını; bağlantı kapalıyken ACK gelmeyen örneğin kuyrukta kaldığını ve bağlantı geri geldiğinde ACK sonrası silindiğini doğrula.
- [ ] Saat durumu ekranında pil/şarj, son rapor, hedef uyumu ve PING/PONG ölçümünü gerçek saatte doğrula; rapor 5 dakikadan eskiyken uyarı gösterildiğini ve Yenile'nin hem yeni durum raporu hem de saklanan adım örneklerini istediğini kontrol et.
- [ ] Telefon-saat bağlantısını kesip yeniden kur; son raporun eski/yenilendi durumlarını, günlük hedefin iki yönde uzlaşmasını ve aynı anda iki cihaz adım sayarken birleşik toplamı karşılaştır.
