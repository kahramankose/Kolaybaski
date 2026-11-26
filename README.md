# Kolay Baskı

Wi-Fi'ı olmayan USB yazıcıdan (Epson L110 için yazıldı) telefondan **USB OTG** ile çıktı almak için sade bir Android uygulaması.

## Ne yapar?
- PDF ve fotoğraf yazdırır (birden çok fotoğraf = birden çok sayfa)
- Sayfanın seçtiğin kağıda nasıl oturacağını önizlemede gösterir
- Kopya sayısı, renkli / siyah-beyaz, A4 / A5 / 10×15, kalite, sayfa aralığı
- **Bir kağıda 1, 2 ya da 4 sayfa**, **ölçek** (Sığdır / Doldur / Gerçek boyut)
- **Elle çift taraflı** baskı (önce ön yüzler, kağıtları çevirip arka yüzler)
- **Paylaş → Kolay Baskı** ile başka uygulamalardan dosya alır
- Android'in kendi **Yazdır** menüsüne yazıcı olarak eklenir (Chrome, Galeri, Drive...)
- Yazıcı takılınca uygulamayı kendiliğinden açmayı önerir
- Tek sayfalık **test sayfası** ile bağlantıyı denersin

## Kurulum (bir kerelik)
1. Bilgisayara **Android Studio** kur (ücretsiz): https://developer.android.com/studio
2. Bu klasörü aç: *File → Open → KolayBaski*. Gradle ilk seferde gerekli dosyaları indirir (birkaç dakika).
3. Telefonda **Geliştirici seçenekleri**ni aç: *Ayarlar → Telefon hakkında → Yapı numarası*na 7 kez dokun.
   Sonra *Geliştirici seçenekleri → USB hata ayıklama*yı aç.
4. Telefonu USB ile bilgisayara bağla, Android Studio'da yeşil ▶ (Run) düğmesine bas.

APK dosyası istersen: *Build → Build App Bundle(s) / APK(s) → Build APK(s)*. Dosya
`app/build/outputs/apk/debug/app-debug.apk` içinde oluşur; telefona atıp kurabilirsin.

## Kullanım
1. Yazıcıyı aç, OTG adaptörü + yazıcının USB kablosuyla telefona tak.
2. Android "Kolay Baskı bu cihaza erişsin mi?" diye sorar → **Her zaman** işaretleyip Tamam.
3. Önce **Test sayfası yazdır** ile dene.
4. Yazdırırken uygulamayı kapatabilirsin; ilerleme ve **İptal** bildirim panelinde görünür.
   Bir baskı sürerken yenisini gönderirsen **sıraya girer**; ana ekrandaki *Yazdırma kuyruğu* kartından
   sıradaki işleri tek tek ya da topluca iptal edebilirsin. Telefonun Yazdır menüsünden gelen işler de aynı sıraya girer.
5. **Kalite ve hız:** Taslak (360×180 dpi, en hızlı, soluk), Normal (360 dpi), Yüksek (720 dpi, fotoğraflar için, yavaş).
   *Diğer ayarlar → Tek yönlü baskı* daha yavaştır ama ince çizgiler daha düzgün çıkar. Seçimler hatırlanır.
6. **Yazıcı bakımı** (ana ekran → Yazıcı bakımı): nozul kontrol deseni, kafa temizliği ve mürekkep tazeleme sayfası.
   Komutlar Gutenprint'in `escputil` aracıyla bayt bayt aynıdır; Wi-Fi köprüsü üzerinden de çalışır.
   Art arda 3 temizlikten sonra uygulama uyarır: yazıcıyı kapatıp en az 6 saat bekletmek genelde daha etkilidir.
7. **Bir kağıda / Ölçek:** 2 sayfada sayfalar yan yatırılıp üst-alt yerleşir (kağıdı yan çevirince soldaki 1., sağdaki 2.),
   4 sayfada 2×2. *Doldur* kağıdı boşluksuz kaplar (taşan kenar kırpılır), *Gerçek boyut* PDF'i %100 basar.
8. **Elle çift taraflı:** İlk seferde *Yazıcı bakımı → Çift taraflı baskı ayarı* denemesini yap (2 kağıt).
   Sonra belgede *Çift taraflı (elle)*'yi aç → *Ön yüzleri yazdır*. Bitince çıkan desteyi sırasını bozmadan
   yan kenarından çevir, üst kenar aşağıda olacak şekilde arka tepsiye koy → *Arka yüzleri bas*.
   Tek sayıda sayfada son kağıdın arkası boş geçer (sıra kaymasın diye yazıcı o kağıdı boş çıkarır).
9. Sistem Yazdır menüsü için: *Ayarlar → Bağlı cihazlar → Yazdırma → Kolay Baskı*'yı aç.

## Wi-Fi ile yazdırma (eski telefon köprü olarak)
Wi-Fi'ı olmayan yazıcıyı evdeki ağa açmak için kullanılmayan bir Android telefon (Android 6+) yeterli.

1. İki telefona da Kolay Baskı'yı kur.
2. **Eski telefon:** Yazıcıyı OTG ile tak → Kolay Baskı → alttaki **Bu telefonu köprü yap** → **Köprüyü başlat**.
   Yazıcı izni sorarsa *Her zaman* + Tamam. Bildirim çubuğunda "köprü açık" görünür; ekranı kapatabilirsin.
3. **Asıl telefon:** Ana ekranda **Wi-Fi köprü**'yü seç. Köprüyü ağda kendisi bulur.
   Bulamazsa eski telefondaki köprü ekranında yazan IP'yi **IP gir** ile yaz.
4. Gerisi aynı: PDF/fotoğraf seç → Yazdır. Sistem *Yazdır* menüsü de Wi-Fi köprüsünü kullanır.

Notlar:
- İki telefon aynı Wi-Fi'de olmalı. Evin dışından çalışmaz (bilerek; modemde port açmak güvenli değil).
- Eski telefonun sürekli şarjda kalması için **şarj girişli OTG adaptörü** gerekir; her telefon OTG modunda şarj olmaz.
- Eski telefonda *Ayarlar → Pil*'den Kolay Baskı'yı "kısıtlama yok" yap, yoksa sistem köprüyü kapatabilir.
- Modemin eski telefona hep aynı IP'yi vermesi için modem arayüzünden "sabit IP / DHCP rezervasyonu" yapabilirsin.
- Bonus: Köprü standart "ham 9100" portunu dinler. Bilgisayarda Epson L110 sürücüsü kuruluysa, yazıcıyı
  *Standart TCP/IP bağlantı noktası → (köprünün IP'si), RAW 9100* olarak ekleyip bilgisayardan da basabilirsin.

## Sorun giderme
| Belirti | Ne yap |
|---|---|
| "Yazıcı bulunamadı" | Yazıcı açık mı? OTG adaptörü çalışıyor mu (bir USB bellekle dene)? Bazı telefonlarda *Ayarlar → OTG* anahtarı var. |
| Anlamsız karakterler basıyor | Eski (ilk) sürüm kurulu kalmış olabilir; uygulamayı kaldırıp yeni APK'yı kur. |
| Renkler birbirine göre kaymış | Bana fotoğrafını at; renk kafası kaydırma değerlerini ayarlarız. |
| Yazıcı hiç tepki vermiyor | Uygulamayı kapat, kabloyu çıkar-tak, yazıcıyı kapatıp aç. |
| Çizgili/bantlı çıktı, eksik renk | *Yazıcı bakımı → Nozul kontrolü*; desende kopukluk varsa *Kafa temizliği*, sonra tekrar kontrol. |

## Nasıl çalışıyor? (teknik)
- `printer/` — Epson L110 sürücüsü (**ESC/P2**). L110, Epson'ın genel ESC/P-R dilini değil eski ESC/P2'yi
  konuşur; komut dizisi açık kaynak [Gutenprint](https://gimp-print.sourceforge.io/)'in "Epson L210" tanımından
  (aynı baskı mekanizması) çıkarıldı ve Gutenprint'in gerçek çıktısıyla bayt bayt karşılaştırıldı.
  Telefon sayfayı seçilen çözünürlükte (360×180 / 360 / 720 dpi) çizer, CMYK'ya ayırır, iki nokta boyuyla tramlar ve kafayı yazılımla örgüler
  (softweave; macenta/sarı nozul grupları 120/240 satır kaydırmalı).
- `usb/` — Android USB Host API ile yazıcı arayüzünü bulur, 16 KB'lık paketlerle veri gönderir.
- `render/` — PDF'ler için Android'in `PdfRenderer`'ı, fotoğraflar için EXIF dönüşlü çözümleme.
  Sayfa 128 satırlık şeritler halinde işlenir; telefonda az bellek harcar.
- `service/` — Android yazdırma servisi.
- `bridge/`, `net/` — köprü modu (9100 portunda dinler, mDNS ile kendini duyurur) ve Wi-Fi üzerinden gönderim.
  İnternet izni yalnızca bu yerel ağ bağlantısı için var; uygulama dışarıya hiçbir veri göndermez.
- `ui/` — Jetpack Compose + Material 3 arayüz (Android 12+'da duvar kağıdı renklerini alır).

Mürekkep seviyesi okuma ve kenarlıksız foto baskı henüz yok. Uygulama Android 6.0 ve üstünde çalışır.
