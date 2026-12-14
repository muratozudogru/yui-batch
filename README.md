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
