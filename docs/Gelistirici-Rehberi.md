# Spring Batch ile müşteri aktarımı

İlk kez kodu okuyorsan `examples/02-karisik.csv` ile başla. İlk yüklemede iki yeni müşteri, bir mükerrer kayıt ve bir hatalı satır görmelisin. Filtreleme veya sıralama yapmadan bu dört kaydı debugger'da izlemek, dosya durumu ile Batch işinin durumunu ayırt etmeyi kolaylaştırır.

## Projeyi çalıştırma

JDK 21 ile proje klasörünü Maven projesi olarak aç. IntelliJ'den çalıştırırken `docker compose up -d --wait db` ile PostgreSQL'i başlat, ardından `com.example.imports.Application.main` metodunu çalıştır. Uygulama 8080, veritabanı 5432 portunu kullanır. Her iki servisi konteynerde çalıştırmak için `docker compose up --build` yeterlidir.

[Swagger UI](http://localhost:8080/swagger-ui/index.html) içinde POST /imports işlemini aç. **Try it out** ile dosya adını gir, örnek CSV gövdesini gönder. Terminalden aynı dosyayı yüklemek için:

```bash
curl -i 'http://localhost:8080/imports?filename=02-karisik.csv' \
  -H 'Content-Type: text/csv; charset=UTF-8' --data-binary @examples/02-karisik.csv
```

Yanıttaki `Location` işlem özetinin yoludur. Örneğin `Location: /imports/<id>` için `http://localhost:8080/imports/<id>` adresini aç. İlk yanıt kuyruğa alınmayı bildirir; asıl sonuç özetteki `status` alanındadır.

## Bir dosyanın izlediği yol

1. **Imports.upload** baytları doğrudan işlem numarasına ait dosyaya yazar. Başlık ve boyut kontrollerinden geçen yükleme `imports` tablosuna `Pending` olarak eklenir. `CsvSource` UTF-8 BOM’u tanır ve sekiz başlığın sırasını denetler.
2. **Worker.dispatch** yaklaşık 300 ms aralıkla boş çalışan yeri arar. PostgreSQL'de en eski bekleyen işi seçer, `Processing` olarak işaretler ve dosyayı havuzdaki bir çalışana verir. Varsayılan eşzamanlı dosya sayısı üçtür.
3. **Worker.process** kayıt sayısını kontrol eder, toplamı yazar ve işlem UUID'sini parametre olarak vererek `customerImport` işini başlatır. Bir *job* bu dosyanın Batch çalıştırmasıdır. İşin tek adımı (*step*) `writeCustomers` adını taşır.
4. **BatchConfig.Reader** her okuma çağrısında bir kaydın başlangıç satırını ve alanlarını döner. Spring Batch varsayılan 1.000 kaydı bir grup (*chunk*) halinde **Records.write** metoduna verir. Dosya sonundaki daha küçük grup da yazılır.
5. **Records.write** eksikleri, format hatalarını ve kolon sayısını kontrol eder. Geçerli satırın sekiz orijinal değerinden SHA-256 üretir. PostgreSQL aynı hash zaten varsa eklemeyi atlar. Aynı transaction içinde müşteri kayıtları, hata kayıtları ve sayaçlar yazılır. Eşik geçen grupların ilerleme logu commit sonrasında çıkar.
6. **Worker.process** Batch sonucu tamamlandığında `imports.status` değerini hatalı satır sayısına göre belirler. Bu nedenle Batch logundaki `COMPLETED` ile kullanıcı özetindeki `Partially Completed` aynı dosya için birlikte görülebilir. Normal bitişte kaynak CSV silinir; **Errors** raporu veritabanından okur.

## İlk hata kaydını debugger ile izleme

`Records.write` içindeki `for (var row : rows)` satırına breakpoint koy. Örnekte 2. ve 3. CSV satırı ilk iki müşteriyi oluşturur. 4. satır 2. satırın tekrarıdır. 5. satırda eksik e-posta, `missing` listesine `Email` ekler. Mükerrer kararı SQL yazımında verilir; boş e-posta ise daha yazım başlamadan hata listesine girer.

| Bir değişiklik yapacaksan | Önce buraya bak |
|---|---|
| Telefon, tarih veya e-posta formatı | `Records.valid` ve `validDate`. Kolon indekslerinin sırası `CsvSource.HEADER` içinde. |
| İşlenen, hatalı veya mükerrer sayısı | `Records.write` sonundaki INSERT sonuçları ve UPDATE. İşlenen = başarılı + hatalı + mükerrer. |
| CSV/HTML raporunda kolon sırası | `Errors.header` ve `ErrorRow.columns`. JSON ve HTML sayfalı, CSV tüm hataları içerir. |
| Dosya boyutu, kayıt sayısı, paralellik veya grup boyutu | `src/main/resources/application.yml` içindeki `imports` ayarları. Boyut bayt cinsindendir. |

## Test ve bilinen sınırlar

`mvn test` gerçek HTTP ve geçici PostgreSQL kullanır. Tek senaryo için `mvn '-Dtest=UploadFlowTest#importsFourRowsAndReportsOnlyMissingEmail' test` çalıştır. Testte grup boyutu ikidir; bu sayede üçüncü kaydın ilk grubun commit'inden sonra da mükerrer sayıldığı görülür.

Varsayılan sayım modu `background` olduğundan kayıt sınırı reddi yükleme yanıtından sonra görülür. `on-upload` seçildiğinde API sayımı cevap öncesinde yapar; mevcut worker kabul edilen dosyayı yine sayar. Spring Batch metadata tabloları oluşturulur ancak worker yalnızca Pending işleri alır. Yarım kalan Processing işlerini otomatik sürdürme ve 60 saniyelik otomatik bağlantı tekrarı henüz uygulanmamıştır. Kolon sayısı bozuk satırın ayrıştırılmış değerleri saklanır; `originalLine` alanı boş kalır.
