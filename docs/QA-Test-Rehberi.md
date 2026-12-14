# Spring Batch müşteri aktarımı için QA test rehberi

Bu rehber, Customer Import Batch servisinde bir yüklemeyi HTTP isteğinden hata raporuna kadar doğrulamak içindir. Her denemede işlem numarasını saklayın. Yükleme yanıtı ile arka plan işleminin sonucunu ayrı kaydedin.

## Ortamı hazırlama

Proje klasöründe docker compose up --build çalıştırın. IntelliJ ile çalışırken docker compose up -d --wait db komutuyla PostgreSQL’i başlatıp Application.main metodunu çalıştırın. Swagger UI adresi:

[Swagger UI](http://localhost:8080/swagger-ui/index.html)

Temel senaryoya örnekteki müşterilerin bulunmadığı bir QA veritabanıyla başlayın. Paylaşılan ortamda alternatif olarak kopya CSV’de Customer ID değerlerine denemeye özel aynı öneki ekleyin. Tekrarlanan satırlara da aynı değişikliği uygulayın.

## QA01 · Dört satırlık kabul testi

Swagger UI’da POST /imports → Try it out seçin. filename olarak 02-karisik.csv girin, hazır CSV gövdesini gönderin. Projedeki examples/02-karisik.csv ile terminalden aynı denemeyi çalıştırabilirsiniz.

```bash
curl -i 'http://localhost:8080/imports?filename=02-karisik.csv' \
  -H 'Content-Type: text/csv; charset=UTF-8' \
  --data-binary @examples/02-karisik.csv
```

HTTP 202 ve Location başlığını bekleyin. Gövdedeki id ile GET /imports/{id} çağrısını terminal duruma ulaşana kadar yineleyin. Kısa işlemlerde Pending veya Processing gözlenmeden sonuç dönebilir.

| CSV satırı | Girdi | Beklenen sonuç |
| --- | --- | --- |
| 2 ve 3 | İki farklı, geçerli müşteri | 2 başarılı |
| 4 | 2. satırın birebir tekrarı | 1 mükerrer |
| 5 | Email boş | 1 hatalı |

Batch logunda writeCustomers adımı tamamlanır. Kullanıcı özetinde geçiş ölçütü: Partially Completed; total=4, processed=4, successful=2, duplicates=1, invalid=1. Bitiş zamanı dolu olmalı.

## Raporlar ve doğrulama senaryoları

QA02, QA01’de dönen işlem numarasını kullanır. Diğer senaryoları örnek CSV’nin ayrı kopyalarıyla çalıştırın.

### QA02 · Üç rapor biçimini karşılaştırma

```bash
url="http://localhost:8080/imports/$id"
curl -fsS "$url/errors"
curl -fsS "$url/errors?type=csv" -o hatalar.csv
curl -fsS "$url/errors?type=html&page=1&size=50" -o hatalar.html
```

Önce id değişkenine QA01’in UUID değerini atayın. JSON’da tek kayıt, line=5 ve missingFields=Email beklenir. CSV ve HTML aynı satır numarasını, sekiz orijinal alanı ve hata bilgisini göstermeli. Başarılı ve mükerrer kayıtlar raporda yer almaz.

| Senaryo | Uygulama | Beklenen sonuç |
| --- | --- | --- |
| QA03 · Tekrar yükleme | QA01 dosyasını değişiklik yapmadan yeniden gönderin. | Yeni işlem numarası; başarılı 0, mükerrer 3, hatalı 1. |
| QA04 · Alan hataları | Başlık ve tek kayıt bırakın. Email ile Phone boş, Birth Date 2001-02-29 olsun. | Failed; neden “Tüm kayıtlar hatalı”. Tek satırda eksik Email, Phone ve yanlış Birth Date. |
| QA05 · Kolon sayısı | Yeni, geçerli iki satırdan birinin son kolonunu ayıracıyla birlikte kaldırın. | Partially Completed; 1 başarılı, 1 hatalı. Diğer hata kolonunda 7 kolon bulunduğu yazılır. |
| QA06 · Başlık | Başlıktaki First Name ile Last Name yer değiştirsin. | HTTP 400; işlem geçmişinde Failed ve başlık uyuşmazlığı. |
| QA07 · Boş dosya içeriği | Sadece doğru başlığı gönderin. Varsayılan background modunu kullanın. | HTTP 202 ardından Failed; “Dosyada müşteri kaydı bulunamadı”; işlenen 0. |
| QA08 · Sorgular | Geçmişi page=1&size=1 ile alın. Bilinmeyen geçerli bir UUID ile özet isteyin. | Geçmişte en yeni tek işlem. Bilinmeyen işlem için HTTP 404. |

## Sınırlar ve eşzamanlı çalışma

Bu senaryolar için ayrılmış bir QA ortamı kullanın. Varsayılan değerler 250.000.000 bayt, başlık hariç 1.000.000 kayıt, üç eşzamanlı dosya ve grup başına 1.000 kayıttır.

### QA09 · Dosyanın tamamını reddetme

Küçük dosyalarla sınırı doğrulamak için QA ortamında imports.max-records=4 ile yeniden başlatın. Doğru başlıkla dört geçerli ve farklı satır yükleyin; dört satır da işlenmeli. Beşinci satırı ekleyip yeniden yükleyin. background modunda 202 ardından Failed, on-upload modunda ise yükleme yanıtında 400 beklenir. İki durumda da ikinci işlem için processed ve successful sıfır olmalı.

Boyut kontrolünü ayrı deneyin. imports.max-bytes=1024 ile 1.024 bayttan büyük ve başlığı doğru bir dosya gönderin. HTTP 413, işlem numarası ve geçmişte ret nedeni beklenir. Deneme sonunda ayarları geri alın.

### QA10 · Aynı anda gelen yüklemeler

Varsayılan kısıtlarla üçten fazla, yeterince uzun süren dosyayı eşzamanlı gönderin. GET /imports ile izleyin. Bir anda en fazla üç işlem Processing olabilir. Bekleyen işler yüklenme zamanına göre alınır. Eşzamanlı iki dosyada aynı geçerli satır varsa toplamda bir başarılı ve bir mükerrer sayılır.

### QA11 · Büyük dosya ve loglar

250 MB altında, başlık hariç tam bir milyon farklı geçerli satır içeren bir dosya hazırlayın. Yeni veriyle beklenen sonuç bir milyon başarılı kayıttır. Aynı boyut sınırı altında bir satır fazla içeren dosyada hiçbir satır aktarılmamalı. Süre ve tepe bellek kullanımını ortam bilgisiyle kaydedin. Sayısal performans hedefi tanımlanmamıştır.

İlk dosyada işlem numarasıyla INFO kayıtlarını filtreleyin. Varsayılan grup boyutunda %10–%90 ile bitişte %100 görünür. İkinci dosyada aktarım başlamadan ret nedeni görünür.

### Bilinen açıklar ve hata kaydı

Worker yalnızca Pending işleri alır. Spring Batch metadata tabloları oluşsa da otomatik devam ve sınırsız bağlantı tekrarı henüz uygulanmadı. Kolon sayısı hatalı kaydın özgün satır metni henüz saklanmıyor. Bu davranışları ayrı takip edin. Bir sapma bildirirken işlem numarasını, girdi dosyasını, ayarları, HTTP yanıtını, bitiş sayaçlarını ve ilgili log saatini ekleyin. Sentetik müşteri verisi kullanın.
