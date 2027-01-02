# Vatsabun kurulum rehberi (Render, tek hesap)

Şifreleme: **AES-256 + SHA-512**. Sunucu **Render**'da (tek hesap), veritabanı **Neon**'da (ücretsiz, süresi dolmaz). Docker/VPS gerekmez.
Neden Neon? Render'ın ücretsiz Postgres'i 30 günde silinir, tek hesapta yönetmesi dertli. Neon'un ücretsiz planında süre sınırı yok (proje başına 1 GB depolama, ayda 100 CU-saat; 5 dk boşta kalınca uyur, yaklaşık yarım saniyede uyanır). İstersen Render Postgres'i de kullanabilirsin (Adım 2'deki not).

> Bilmen gerekenler: Render ücretsiz web servisi 15 dk trafiksiz kalınca uyur (uyanma ~1 dk); bunu `keepalive.yml` 10 dakikada bir ping atarak engeller. Ayda 750 ücretsiz saat tek servise yeter.

## 1) GitHub deposu
Zip'teki dosyaları bir depoya yükle (`vatsabun`). `.github/workflows/` yolu aynen kalsın.

## 2) Veritabanı: Neon
1. neon.com → ücretsiz hesap → yeni proje (bölge Render ile aynı kıta, örn. Frankfurt).
2. **Connection string**'i kopyala (`postgresql://...sslmode=require`). Sır sayılır.

(Render Postgres kullanmak istersen: Render'da **New → PostgreSQL → Free**, **Internal Database URL**'yi `DATABASE_URL` yap. Ama 30 günde silinir; dolmadan `pg_dump` ile yedekleyip yenisini açman gerekir.)

## 3) Render web servisi
1. dashboard.render.com → **New → Blueprint** → depoyu bağla (`render.yaml` okunur).
   Blueprint olmazsa: **New → Web Service**, Runtime **Docker**, Root Directory `server`, Plan **Free**, Health Check Path `/healthz`.
2. Ortam değişkenleri:
   - `DATABASE_URL` = Neon connection string
   - `JWT_SECRET` = otomatik üretilir (elle: `openssl rand -hex 32`)
   - `BREVO_API_KEY`, `MAIL_FROM` (Adım 4)
3. Deploy bitince adres `https://vatsabun-xxxx.onrender.com` olur. Aç → `{"ok":true}` (ilk açılış ~1 dk).
HTTPS otomatik, alan adı gerekmez.

## 4) E-posta kodu: Brevo (ücretsiz)
1. brevo.com → hesap → **Senders**'a kendi e-postanı ekle, gelen maili onayla.
2. **SMTP & API → API keys** → anahtar → `BREVO_API_KEY`; `MAIL_FROM=Vatsabun <doğruladığın@adresin.com>`.
(Brevo yoksa kod Render **Logs**'ta görünür; sadece kendi denemen için.)

## 5) APK
1. GitHub deposu → **Settings → Secrets and variables → Actions → Variables** → `SERVER_URL` = Render adresin (sonunda `/` yok).
2. **Actions → VatsaBun → Run workflow** → Artifacts'tan `Vatsabun-APK`'yı indir, `Vatsabun.apk`'yı kur → kayıt ol → e-postadaki kodu gir.
`keepalive.yml` aynı `SERVER_URL`'yi kullanır; ayrıca bir şey yapma.

## 6) Bakım ve yedek
- Güncelleme: GitHub'a push et, Render otomatik yeniden dağıtır.
- Yedek: `pg_dump "NEON_BAĞLANTI_ADRESİ" > yedek-$(date +%F).sql` (bilgisayarda PostgreSQL istemcisi kurulu olmalı).
- `JWT_SECRET` değişirse herkesin oturumu düşer.

## Sık sorunlar
| Belirti | Çözüm |
|---|---|
| "Sunucuya ulaşılamadı" | `SERVER_URL` https mi, `/` yok mu? Servis uyanıyor olabilir, 1 dk bekle |
| Deploy "database connection" hatası | `DATABASE_URL` doğru ve tam mı (`sslmode=require` kalsın)? |
| Kod e-postası gelmiyor | Brevo gönderici onaylı mı? Render **Logs**'ta `[mail]`, spam klasörü |
| "mail_failed" | `BREVO_API_KEY` / `MAIL_FROM` yanlış |

---
# Alternatif: kendi VPS'in / Google Cloud e2-micro (Docker ile)

> Gerekenler: e-posta, ödeme kartı (ücretsiz seçenekte de doğrulama için istenir), GitHub hesabı.
> Komutları bilgisayardan yazmak rahattır (Windows'ta PowerShell). Telefondan: Termux/ConnectBot.

---
## 1) Sunucu seç 

**A) Ücretsiz: Google Cloud e2-micro** (Google hesabı istiyor)
- Her ay 1 adet e2-micro (2 paylaşımlı vCPU, 1 GB RAM) ücretsiz; yalnızca ABD bölgelerinde: Oregon `us-west1`, Iowa `us-central1`, South Carolina `us-east1`. 30 GB standart disk dahil. Dış IP ücreti yok.
- Sınır: **ayda 1 GB giden trafik ücretsiz**, fazlası ücretli. Dosya paylaşımı çok olacaksa dar gelir. Hesapta **bütçe uyarısı (örn. 1 $)** kur.
- ABD'de olduğu için Türkiye'den ping yüksek olur (mesajlar yine çalışır, biraz gecikmeli).

Kurulum (console.cloud.google.com):
1. Proje oluştur → **Compute Engine → VM instances → Create instance**.
2. Region: `us-central1` (veya yukarıdakilerden biri). Machine: **E2 → e2-micro**.
3. Boot disk: **Ubuntu 24.04 LTS**, **Standard persistent disk**, 30 GB.
4. Firewall: **Allow HTTP traffic** ve **Allow HTTPS traffic** kutularını işaretle → **Create**.
5. **External IP**'yi not et. (Geçici IP VM yeniden başlarsa değişir: VPC network → IP addresses → o IP'yi **Reserve**; çalışan VM'e bağlı statik IP ücretsiz sayılır, boşta bırakırsan ücret çıkar, dikkat.)
6. Bağlanmak için satırdaki **SSH** düğmesi tarayıcıda terminal açar.

**B) Ücretli ama kolay/yakın: Hetzner Cloud, Contabo, DigitalOcean, Vultr, Linode, IONOS…**
Ubuntu 24.04, 2 GB RAM, IPv4. Ayda birkaç euro/dolar (fiyatlar sık değişiyor, sitesinden bak; bazıları IPv4'ü ayrı sayar). 80/443'ü firewall'dan aç. Avrupa bölgesi seçersen ping düşük olur.

---
## 2) Alan adı (HTTPS için şart)
Uygulama yalnızca HTTPS konuşur. Ücretsiz: **DuckDNS**.
1. duckdns.org → giriş yap → alt alan adı yaz (örn. `vatsabun-ahmet`) → **add domain**.
2. **current ip** kutusuna sunucunun dış IPv4'ünü yaz → **update ip**. Alan adın: `vatsabun-ahmet.duckdns.org`.

---
## 3) Docker kur (sunucuda)
```bash
curl -fsSL https://get.docker.com | sudo sh
sudo usermod -aG docker $USER && exit      # çık, tekrar bağlan
```
**1 GB RAM'li sunucuda (e2-micro) önce takas alanı ekle**, yoksa derleme belleği taşırır:
```bash
sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile
sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
```
`sudo ufw status` "active" ise: `sudo ufw allow 22,80,443/tcp`.

---
## 4) Projeyi al ve ayarla
1. Zip'teki dosyaları GitHub'da bir depoya yükle (`vatsabun`). `.github/workflows/vatsabun.yml` yolu aynen kalsın.
2. Sunucuda:
```bash
git clone https://github.com/KULLANICI_ADIN/vatsabun.git && cd vatsabun
cp .env.example .env
openssl rand -hex 32     # → DB_PASSWORD
openssl rand -hex 32     # → JWT_SECRET
nano .env                # DOMAIN, DB_PASSWORD, JWT_SECRET, MAIL_FROM (Ctrl+O, Enter, Ctrl+X)
```
Depoda sır yok; sırlar yalnız `.env`'de, o da depoya girmez.

## 5) E-posta kodu: Brevo (iki yol için de aynı) (ücretsiz)
1. brevo.com → hesap aç. **Senders**'a kendi e-postanı ekle, gelen maili onayla.
2. **SMTP & API → API keys** → yeni anahtar → `.env`'de `BREVO_API_KEY=`'e yapıştır, `MAIL_FROM=Vatsabun <doğruladığın@adresin.com>`.
(Brevo yoksa kod yalnızca `docker compose logs app` çıktısına yazılır; kendi denemen için.)

## 6) Başlat
```bash
docker compose up -d --build
docker compose ps                  # 3 servis running
docker compose logs -f app         # "Vatsabun sunucusu 3000 portunda..." (Ctrl+C ile çık)
```
Tarayıcıda `https://ALAN_ADIN` → `{"ok":true}`. Sertifika ilk açılışta ~1 dk'da alınır.

## 7) APK (iki yol için de aynı)
1. GitHub deposu → **Settings → Secrets and variables → Actions → Variables** → `SERVER_URL` = `https://ALAN_ADIN` (sonunda `/` yok).
2. **Actions → VatsaBun → Run workflow** → Artifacts'tan `Vatsabun-APK` indir, `Vatsabun.apk`'yı kur → kayıt ol → e-postadaki kodu gir.

## 8) Bakım
```bash
cd ~/vatsabun
git pull && docker compose up -d --build                                       # güncelle
docker compose logs --tail 100 app                                             # günlük
docker compose exec -T db pg_dump -U vatsabun vatsabun > yedek-$(date +%F).sql # yedek (bilgisayarına indir)
```
`JWT_SECRET` değişirse herkesin oturumu düşer. `DB_PASSWORD`'ü veritabanı oluştuktan sonra değiştirme.

## Sık sorunlar
| Belirti | Çözüm |
|---|---|
| "Sunucuya ulaşılamadı" | `SERVER_URL` https mi, `/` yok mu? Tarayıcıda açılıyor mu? |
| Site açılmıyor | DuckDNS IP'si doğru mu, firewall/`ufw`da 80 ve 443 açık mı? `docker compose logs caddy` |
| Derleme "killed" | Takas alanı eklemedin (Adım 3) |
| Kod e-postası gelmiyor | Brevo gönderici onaylı mı? `docker compose logs app` içinde `[mail]`, spam klasörü |
| "mail_failed" | `BREVO_API_KEY` / `MAIL_FROM` yanlış |

## v1.2: GIF anahtarı (isteğe bağlı)
GIF araması KLIPY servisini kullanır (Tenor'un API'si Haziran 2026'da kapandı). Anahtar almak için klipy.com adresinde ücretsiz hesap açıp API anahtarı üret.
GitHub depo > Settings > Secrets and variables > Actions > **Secrets** > New repository secret: adı `KLIPY_KEY`, değeri anahtarın.
Anahtar yoksa uygulama çalışır, yalnızca GIF seçici "anahtar eklenmemiş" der. Anahtarı sohbete yazma.

## v2.0: Sesli / görüntülü arama

- Sohbet başlığındaki telefon ve kamera düğmeleri (yalnız birebir sohbetlerde). Görüntülü aramada kamera, ekran paylaşımı ve ses çıkışı seçimi (hoparlör, ahize, Bluetooth, kulaklık) vardır.
- Medya cihazlar arasında doğrudan (WebRTC, DTLS-SRTP) akar; sunucu yalnız sinyalleşmeyi iletir.
- Aynı Wi-Fi/iyi ağlarda ek ayar gerekmez (Google STUN). Mobil veri / katı NAT'ta bağlanmak için TURN gerekir: ücretsiz bir TURN hesabı (ör. Metered) açıp Render'da şu ortam değişkenlerini ekle:
  `TURN_URLS` (virgülle ayrılmış, ör. `turn:...:80,turns:...:443`), `TURN_USER`, `TURN_PASS`.

## v2.1
- Ayarlar > ARAMA VE VERİ: arama/ekran paylaşımı çözünürlüğü (%100 / %75 / %50) ve veri tasarrufu.
- Arama ekranında sol üstteki geri okuyla mesajlara dönülür; üstte yeşil "Aramaya dön" çubuğu kalır.
- Dosya yöneticisi/galeri "Paylaş" menüsünde Vatsabun görünür; sohbet seçilip gönderilir.
- GIF: KLIPY yanıt biçimi (`data.data[].file.{sm,md}.gif.url`) belgelerine göre düzeltildi.
- Durumlar (24 saat, yazı/foto), Topluluklar (Duyurular grubu + gruplar, katılma yönetici onayıyla), profil ve grup fotoğrafı, profil görünürlüğü (herkes / ortak sohbetliler / seçilen kişiler).
- İki / üç adımlı doğrulama (Ayarlar > Bilgiler): açıkken girişte e-postana kod gelir. Telefon numaran varsa ve sunucuda SMS hizmeti kuruluysa ikinci bir kod da SMS ile gelir; hesap kurtarma kodu da numaraya gider.
  SMS için Render ortam değişkenleri (Twilio hesabı gerekir, ücretlidir): `TWILIO_SID`, `TWILIO_TOKEN`, `TWILIO_FROM`. Tanımlı değilse yalnız e-posta kodu istenir.
- Not: durumlar ve profil/grup fotoğrafları uçtan uca şifreli değildir (sunucuda düz saklanır); mesajlar ve sohbet dosyaları şifreli kalır.
- Resmi hesap: `vatsabun.org@gmail.com` adresiyle (e-postası doğrulanmış) kayıt olan hesap rozet alır ve katıldığı her grupta yönetici olur; başkaları onu gruptan çıkaramaz (kendi çıkabilir). Adresleri Render'da `OFFICIAL_EMAILS` (virgülle) ile değiştirebilirsin.

## Resmi hesap, tepkiler, duyuru (v2.2)
- `OFFICIAL_EMAILS` (varsayılan vatsabun.org@gmail.com): ban, her grupta otomatik yönetici, herkese duyuru. Mesajları OKUYAMAZ.
- Tepkiler (`PUT /api/chats/:id/messages/:mid/reaction`) ve duyurular sunucuda düz metindir (E2E değil).

## v2.4 (yapay zeka kaldırıldı)
Yapay zeka özelliği kaldırıldı; Render'daki `GEMINI_API_KEY`, `GROQ_API_KEY`, `GEMINI_MODEL`, `GROQ_MODEL` ve GitHub'daki `GEMINI_KEY` gizli anahtarını silebilirsin (kullanılmıyor).

Yeni özellikler: anketler, kaybolan mesajlar (24 saat / 7 gün / 30 gün), sohbet kilidi (PIN yalnızca cihazda), konum paylaşımı, QR ile kişi ekleme, kanallar, çıkartma yapma, yıldızlı mesajlar (yalnızca cihazda).

Gizlilik notu: mesaj içerikleri (anket sorusu/seçenekleri, konum dahil) uçtan uca şifrelidir. Ancak **anket oyları, tepkiler, duyurular ve kanal paylaşımları sunucuda düz metin** tutulur; kaybolan mesaj süresi de sunucuda bilinir. Kilitli sohbet listesi ve yıldızlar yalnızca telefondadır.

Sunucuyu güncelledikten sonra Render'da yeniden dağıtım (deploy) yapılmalıdır; yeni tablolar ilk açılışta kendiliğinden oluşur.

## v2.5
Yeni: mesaj iletme, taslak, tek seferlik fotoğraf (birebir), zamanlanmış mesaj, kod mesajı, ortak yapılacaklar listesi, yuvarlak video mesajı, canlı konum.

- Render'da yeniden dağıtım gerekir (yeni tablo ve sütunlar kendiliğinden oluşur).
- Zamanlanmış mesajlar Render uyuyorsa sunucu uyanınca gider.
- Liste işaretleri sunucuda düz numara olarak tutulur; madde metinleri şifrelidir.
- Herkes v2.5'e güncellemeli; eski sürüm yeni mesaj türlerini göremez.

## iOS (2.6) ve sürüm yayınlama

Kaynaklar `ios/` klasöründe, derleme betiği `ios/build.sh` (Xcode projesi yok).

1. Zip'i depoya yükle.
2. Depoda `.github/workflows/vatsabun.yml` dosyasını oluştur ve gönderilen içeriği **bir kez** yapıştır (zip bu klasöre yazamaz).
3. Eski `ac.yml`, `build.yml`, `ios.yml`, `releases.yml` dosyalarını sil (`keepalive.yml` kalsın).
4. **Actions → VatsaBun → Run workflow**: zip açılır, APK ve IPA derlenir, ikisi tek sürümde yayınlanır.
5. Derleme hata verirse iş akışı sayfasının altındaki hata özetinin ekran görüntüsünü al.
6. GIF için `KLIPY_KEY` gizli anahtarı aynen kullanılır.
7. Uygulama içi güncelleme denetimi için depo herkese açık olmalı.

iOS sınırları:

- Uygulama kapalıyken bildirim gelmez (ücretli Apple geliştirici hesabı gerekir).
- Ekran paylaşımı yalnızca Vatsabun'un kendi ekranını gösterir.
- Ekran görüntüsü engeli belgelenmemiş bir yönteme dayanır, her iOS sürümünde çalışmayabilir.
- Canlı konum yalnızca uygulama açıkken güncellenir.
- Başka uygulamadan **dosya** "Vatsabun'da aç" ile gelir. **Link/metin** için Kestirmeler'de "Paylaşım sayfasında göster" açık bir kestirme yap: girdiyi "URL kodla", sonra `vatsabun://share?text=` sonuna ekleyip "URL'leri aç".
- Hiçbiri gerçek cihazda denenmedi.

Oturum anahtarları Anahtarlık'ta saklanır; Anahtarlık çalışmazsa uygulamanın korumalı dosya alanına yazılır.

## 2.7: tam ekran arama ve uygulama içinden güncelleme

- `.github/workflows/vatsabun.yml` dosyasını yeni hâliyle **bir kez** elle yapıştır (silip yeniden oluşturma, düzenle). Sonraki sürümlerde gerek kalmaz; sürüm numarası `android/app/build.gradle.kts`, notlar `RELEASE_NOTES.md` dosyasından okunur.
- 2.7'ye ilk geçiş elle: eski sürüm GitHub sayfasını açar, `VatsaBun.apk`'yı indirip üstüne kur (uygulamayı silme). Sonraki güncellemeler uygulamanın içinden kurulur.
- İlk uygulama içi güncellemede Android "bu kaynaktan yüklemeye izin ver" ister. Bazı telefonlar (ör. Xiaomi/POCO) kurulum onayı da sorabilir.
- Gelen arama ekranı için: Bilgiler > Aramalar ve arama ekranı bölümündeki izinleri aç. Xiaomi/POCO'da "Kilit ekranında göster", "arka planda açılır pencere" ve otomatik başlatma da açık olmalı. "Arka planda bağlı kal" kapalıysa uygulama kapalıyken arama gelmez.
- iOS'ta uygulama kapalıyken arama ekranı açılamaz (ücretli Apple geliştirici hesabı gerekir).
- İmza anahtarı depoda olduğu için VatsaBun APK'sını yalnızca kendi deponun sürümlerinden kur.

## 2.8: dosyalar uygulamanın içinde

- `.github/workflows/vatsabun.yml` içindeki `gradle-version` değeri **8.13** oldu. Dosyayı GitHub'da düzenleyip yeni hâlini yapıştır (silip yeniden oluşturma). Eski hâliyle Android derlemesi hata verir.
- Android: HTML, Firefox motoruyla açılır. Betik ve internet kapalıdır; güvendiğin dosyada "Tam mod"a bas.
- Word, Excel, PowerPoint dosyalarında yalnız metin gösterilir. ZIP içindeki dosyalar tek tek açılır.
- Firefox motoru yalnız 64 bit ARM telefonlarda çalışır; 32 bit telefonda HTML'in kaynağı gösterilir.
- Motor yüzünden APK çok büyür; ilk güncellemeyi Wi-Fi'de indir.
- iOS'ta Firefox motoru yoktur; dosyalar Apple'ın önizlemesiyle uygulama içinde açılır.

## 2.9: indirme, tarih, rehber

- Sunucuda yeni bir adres var (`/api/contacts/match`). Zip açıldıktan sonra Render'ın yeniden yayınladığını kontrol et; etmediyse "Manual Deploy" de.
- Rehber: Ayarlar > Profil ve gizlilik > "Rehberi kullan". Eşleşme, karşıdaki kişinin hesabındaki telefon (son 10 hane) ya da e-posta rehberinde varsa olur.
- İsim verme: kişi bilgisinde "İsim ver"; grupta üyenin üstüne dokun. İsimler yalnız o telefonda durur; uygulama silinirse gider.
- Yanıtlarda karşıya her zaman hesap adı gider, senin verdiğin isim gitmez.
- Android'de indirilenler "İndirilenler/VatsaBun" klasörüne, iOS'ta fotoğraf ve video galeriye, diğerleri seçtiğin klasöre kaydedilir.

### Derleme düzeltmesi: `checkDebugDuplicateClasses`

Firefox motoru (GeckoView) kendi WebRTC sınıflarını da taşıdığı için aramalardaki WebRTC kütüphanesiyle çakışıyordu. Aramalar artık paket adı `livekit.org.webrtc` olan sürümü kullanıyor. `vatsabun.yml` değişmedi. Güncellemeden sonra sesli, görüntülü ve ekran paylaşımlı aramayı bir kez deneyin.

## 2.9.1: dosya düzeni (Android)

- Bakılan dosyalar: `Android/media/com.vatsabun.app/VatsaBun/<hesap>/Media/<tür>` (kendi gönderdikleriniz `Sent` alt klasöründe). `.nomedia` sayesinde galeride görünmez.
- İndirilenler: telefonun kök dizinindeki `VatsaBun` klasörü. İlk indirmede "Tüm dosyalara erişim" izni sorulur; verilmezse `İndirilenler/VatsaBun` kullanılır. İzin sonradan Ayarlar > Veri ve kalite > Depolama'dan açılabilir.
- Tek seferlik fotoğraflar klasöre yazılmaz. Kilitli sohbet ve kaybolan mesaj dosyaları uygulamanın gizli alanında kalır. Herkesten silinen mesajın kopyası, uygulama silindiğini öğrenince kaldırılır (indirdikleriniz kalır).
- Çıkış yapmak klasörü silmez; hesabı silmek o hesabın klasörünü siler.
- Klasördeki dosyalar şifresizdir: dosya erişimi olan uygulamalar görebilir.
- `Databases` / `Backups` klasörü yoktur, çünkü mesajlar telefonda veritabanında değil sunucuda şifreli durur.

