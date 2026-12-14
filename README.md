# Müşteri CSV aktarımı

İlk entegrasyon senaryosu Spring Boot, Spring Batch ve PostgreSQL kullanır. Java 21 ve Maven ile `mvn test` komutu testi çalıştırır. Test kendi geçici PostgreSQL sunucusunu başlatır.

Uygulamayı başlatmak için proje klasöründe:

```sh
docker compose up --build
```

CSV içeriği doğrudan istek gövdesinde gönderilir. Örnek:

```sh
curl -i 'http://localhost:8080/imports?filename=musteriler.csv' \
  -H 'Content-Type: text/csv; charset=UTF-8' --data-binary @musteriler.csv
```

Yanıttaki `Location` işlem özeti adresidir. Bu adrese `/errors` eklenerek hatalı satırlar alınır. CSV raporu için `?type=csv`, HTML için `?type=html` kullanılır.

Dört satırlık test iki geçerli kayıt, ilk kaydın tekrarı ve e-postası eksik bir kayıt gönderir. Dosya iki ayrı Spring Batch grubunda işlenir. Test HTTP yanıtlarını, müşteri tablosunu ve işlem sonunda yüklenen dosyanın silindiğini kontrol eder.

## Swagger ve ekip rehberleri

Uygulama çalışırken [Swagger UI](http://localhost:8080/swagger-ui/index.html) üzerinden CSV gönderebilir, geçmişi, işlem özetini ve hata raporunu sorgulayabilirsin. [OpenAPI sözleşmesini JSON olarak aç](http://localhost:8080/v3/api-docs).

- [Geliştirici rehberi](docs/Gelistirici-Rehberi.md) örnek dosyayı yüklemeden Spring Batch grubunun commit edilmesine kadar izler.
- QA test rehberi ([Markdown](docs/QA-Test-Rehberi.md) · [Word](docs/QA-Test-Rehberi.docx)) örnek girdileri, HTTP yanıtlarını, sayaçları ve eşzamanlı yükleme kontrollerini içerir.
