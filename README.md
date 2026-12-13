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
| Wear OS yerel adım ve hedef kaydı | **Kısmen uygulandı** | Health Services pasif adım pencereleri saatin yerel SQLite veritabanına kaydedilir; hedef değişikliği Data Layer üzerinden telefona aktarılır. Çift cihaz adım birleştirmesi PR #7 kapsamındadır; fiziksel cihaz testi gereklidir. |
| Wear OS premium çok sayfalı UI | **Kısmen uygulandı** | Kaydırmalı Adımlar, Aktif Yürüyüş, Bugün, Saat Durumu ve Günlük Hedef ekranları; adım/hedef animasyonu, yürüyüş başlat/duraklat/bitir, durum göstergeleri ve AdımRotam vektör logosu. Adım uzunluğundan hesaplanan mesafe/tempo/kalori tahminidir; saat GPS rotası henüz kaydedilmez. |
| Telefon Saat Durumu ekranı | **Kısmen uygulandı** | Data Layer düğüm bağlantısı, son durum raporu, pil/şarj, model/uygulama sürümü, saat ham adım örnekleri, birleştirilmiş toplam, hedef karşılaştırması, son örnek ve bilek bilgisi. RTT ping/pong denemesi bulunur; fiziksel taşıyıcı türü/Bluetooth RSSI gibi alçak seviye bağlantı sağlığı Android tarafından güvenilir biçimde sunulmaz. Gerçek cihaz testi gereklidir. |
| Akıllı yüzük entegrasyonu | **Yok** | Ayrı bir yüzük entegrasyonu uygulanmadı. |
| Canlı adım adım navigasyon | **Yok** | Track Back yalnızca kayıtlı rotanın ters çizimidir. |
| Vektör harita / çevrimiçi harita indirme | **Yok** | Offline/gizlilik yaklaşımı gereği ağdan harita indirme yapılmaz. |
| Splits/laps ve gelişmiş tempo analizi | **Yok** | Şimdilik örneklerden oluşturulan yaklaşık tempo grafiği bulunur. |

## Mimari

- **Kotlin, Jetpack Compose ve Material 3** arayüz.
- **SQLiteOpenHelper** ile cihazda yerel kayıt; saat kendi `adimrotam_wear.db` veritabanını kullanır.
- **Modüller:** `app` telefon UI/depolama ve Saat Durumu ekranı, `shared` platform bağımsız senkron veri tipleri ve adım çakışma politikası, `wear` Wear OS uygulaması, Health Services pasif adım toplama ve cihaz durumu raporu.
- **Wear status protokolü:** Saatin pil/model/sürüm/bugünkü örnek/son örnek/hedef/bilek/Health Services durum anlık görüntüsü Wear Data Layer üzerinden paylaşılır. Telefon RTT ölçümü için hafif bir `PING/PONG` mesajı kullanır.
- **Saat arayüzü:** Adım/hedef halkası, yerel yürüyüş oturum kontrolleri, günlük özet, bağlantı/pil durumu ve telefona eşitlenen günlük hedef sayfaları yatay kaydırmayla açılır. Yuvarlak ekran odaklı, koyu zeminli ve kısa metrik kartlı bir düzendir.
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

Wear OS geliştirmesi ayrı PR aşamalarıyla ilerler: (1) modül ve yerel saat adım kaydı, (2) çift yönlü Data Layer senkronizasyonu ve çifte sayım koruması, (3) saat sağlık/durum raporu ve temel premium çok sayfalı arayüz, (4) saat GPS yürüyüş izi ve sensörleri ayrı bir kapsam olarak değerlendirme, (5) Tile/Complication ve çevrimdışı/izin/bağlantı sağlamlaştırması. Bu PR'da saat arayüzündeki mesafe, tempo ve kalori adım uzunluğundan tahmin edilir; donanım tabanlı GPS yürüyüş rotası olarak sunulmaz. Akıllı yüzük entegrasyonu bu kapsama dahil değildir. Telefon ve saat için INTERNET izni eklenmeyecektir.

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


## Wear OS saat durumu ve arayüz (Stage 3)

### Telefon — Saat Durumu
- **Bağlantı kartı:** Bağlı / bağlı değil / gecikmeli durum, bu oturumda gözlenen bağlı kalma süresi, son başarılı Data Layer güncellemesi, ölçüldüyse ping-pong yanıt süresi ve manuel yenileme.
- **Donanım:** Saatin yayınladığı pil yüzdesi, şarj bilgisi, model, uygulama sürümü, son durum raporu ve Health Services durumu.
- **Adım eşitlemesi:** Saat kaynaklı ham örnek toplamı, telefonun aralık birleştirmesi sonrası günlük toplamı, saat ve telefon hedefleri, son örnek zamanı ve son örnekte biliniyorsa on-body durumu.
- **Sınırlar:** Data Layer bağlı düğüm bilgisini verir; fiziksel aktarımın her zaman doğrudan Bluetooth üzerinden gerçekleştiğini, Bluetooth RSSI değerini veya bilekte olma durumunu her donanımda garanti etmez. Bu alanlar uydurulmaz; bulunmuyorsa “veri yok” gösterilir. Ping ölçümü, uygulamanın PING/PONG mesajına yanıt alabildiği durumda kullanılabilir.
- **Yenileme:** Ekran ilk açıldığında ve manuel yenilemede durum kontrol edilir; son durum, bağlantı ve eşitleme bilgileri ayrıca aralıklarla tazelenir.

### Wear OS — sayfalar
1. **Adımlar:** Animasyonlu hedef halkası, toplam adım, kalan hedef, yaklaşık mesafe/kalori ve telefon bağlantı noktası.
2. **Aktif Yürüyüş:** Yerel oturum başlatma, duraklatma/devam ve bitirme; süre, oturum adımı, yaklaşık mesafe ve tempo.
3. **Bugün:** Günlük adım/hedef, yaklaşık mesafe/kalori, aktif/son oturum özeti ve Health Services durumu.
4. **Saat Durumu:** Telefonun bağlantısı, pil yüzdesi, son telefon eşitlemesi ve adım servisi/izin durumu.
5. **Günlük Hedef:** Saatten hedefi 500 adım aralıklarla değiştirme ve etkinlik izninin eksik olup olmadığını görme.

### Görsel sistem
- Telefon ve saatte ortak gece laciverti `#050B15`, panel laciverti `#101A2A`, turkuaz vurgu `#38E0D0`, mavi `#55B9FF`, iyi `#36C98F`, uyarı `#F2BD4B`, kopuk/hata `#FF6878`.
- Telefonda 24–26 dp yuvarlatılmış kartlar, büyük sayısal metrikler ve ikili metrik kartları; saat ekranında kompakt 15–18 dp paneller ve okunabilir büyük adım/süre sayıları.
- Saat ana sayfasında sayısal değişim ve hedef halkası yumuşak animasyonla güncellenir; ambient modunda animasyon dışarıdan belirgin biçimde azaltılır. Tıklanabilir eylemlerde dokunsal geri bildirim denenir.
- Wear uygulama simgesi ve başlık işareti depodaki AdımRotam marka simgesine dayanan yerel vektör drawable'dır.

**Henüz gerçek cihazda doğrulanması gerekenler:** Telefon + gerçek Galaxy Watch eşleştirmesi, RTT sürelerinin ve bağlantı tekrarlarının gözlenmesi, pil/şarj raporlaması, on-body veri bulunabilirliği ve yuvarlak/kare farklı ekran yoğunlukları. CI bu donanım davranışlarını kanıtlamaz.

**Yeni kabul kontrol listesi:**
- [ ] Wear APK başlatıcı simgesinde AdımRotam logosu görünür.
- [ ] Saatte beş sayfa sağa/sola kaydırılır; ambient modda kontroller gizlenir/azaltılır.
- [ ] Saatte hedef değişikliği telefona, telefonda hedef değişikliği saate yansır.
- [ ] Saatte yürüyüşü başlat/duraklat/devam/bitir; uygulama kapanıp açıldığında devam eden oturum durumu korunur.
- [ ] Saat adım örnekleri telefonda birleştirilmiş toplamda görünür; yinelenen DataItem'lar toplamı büyütmez.
- [ ] Saat çevrimdışıyken adım/hedef ekranı yerel verilerle çalışır; tekrar bağlanınca durum raporu ve hedef/adım eşitlemesi gelir.
- [ ] Pil bilinmiyor, izin reddi, saat bağlantısı yok ve hiç senkron yapılmamış boş durumları çökmeden görünür.
- [ ] Telefonda Saat Durumu ekranında yenileme ve PING/PONG yanıt süresi kontrol edilir.
- [ ] Her iki manifestte INTERNET izni bulunmadığı doğrulanır.
