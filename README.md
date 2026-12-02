# DevLens Backend

LLM tabanli code review platformu **DevLens**'in backend servisi.

**Teknolojiler:** Java 21 · Spring Boot 4.2 · Spring Web MVC · Spring Data JPA · PostgreSQL 17 · Flyway · Lombok · Actuator

## Gereksinimler

- **JDK 21** (IntelliJ: *File > Project Structure > SDK* → 21)
- **Docker Desktop** (local veritabani icin)
- Maven kurmaniza gerek yok, proje icindeki `mvnw` wrapper'i kullanilir.

## Hizli baslangic

```powershell
# 1) (Opsiyonel) ortam degiskenleri
copy .env.example .env

# 2) Veritabanini baslat
docker compose up -d

# 3) Uygulamayi calistir
.\mvnw.cmd spring-boot:run      # macOS/Linux: ./mvnw spring-boot:run
```

Kontrol:

- http://localhost:8080/api/v1/ping
- http://localhost:8080/actuator/health

## Analiz akisi

Backend, PR diff'ini AI servisine (`devlens-ai`) gonderir, donen bulgulari dogrulayip kaydeder.
Analiz GitHub webhook'u ile ya da (gelistirmede) elle tetiklenir.

### GitHub webhook'u

`POST /api/v1/webhooks/github`: PR acildiginda, yeniden acildiginda, yeni commit geldiginde ve
taslaktan cikarildiginda diff GitHub'dan cekilir, analiz edilir ve PR'a satir yorumlu bir inceleme
yazilir. Imzasi (`X-Hub-Signature-256`) dogrulanmayan istek reddedilir. Taslak PR'lar atlanir.
Analiz sirasinda PR'a yeni commit gelirse eski sonuc yorum olarak yazilmaz.

Kimlik iki yoldan biriyle verilir; ikisi de ayarliysa **GitHub App** kullanilir. Uygulama acilirken
hangisinin secildigini loga yazar (`GitHub kimligi: ...`).

| | GitHub App (onerilen) | Kisisel token |
|---|---|---|
| Yorumu kim yazar | `<app-adi>[bot]` | Token sahibi |
| Hangi repolar | App'in kuruldugu repolar | Token'in izin verdigi repolar |
| `.env` | `GITHUB_APP_ID`, `GITHUB_APP_PRIVATE_KEY_PATH` | `GITHUB_TOKEN` |

GitHub App ile backend her repo icin once App JWT'si (private key ile imzali, 9 dk) uretir, onunla
o reponun kurulumunu bulur ve kuruluma ozel 1 saatlik **installation token** alir. Token bellekte
tutulur, bitmesine 5 dakika kala yenilenir.

GitHub App olusturma (bir kez): Organizasyon **Settings > Developer settings > GitHub Apps > New
GitHub App**. Izinler: *Pull requests* read and write, *Contents* read, *Metadata* read. Olay:
*Pull request*. Webhook URL'si tunel adresi, secret `GITHUB_WEBHOOK_SECRET` ile ayni. Olusturduktan
sonra **Generate a private key** ile `.pem` indirin, repo disinda bir klasore koyun ve App'i
**Install App** ile test reposuna kurun.

Kurulum:

1. `copy .env.example .env`, ardindan GitHub App (ya da `GITHUB_TOKEN`) ve `GITHUB_WEBHOOK_SECRET` degerlerini yazin.
2. Yalnizca kisisel token ile: repoda **Settings > Webhooks > Add webhook**: Content type
   `application/json`, ayni secret, yalnizca **Pull requests** olayi. (App'te webhook App ayarindadir.)
3. GitHub `localhost`'a ulasamaz; adresi bir tunel ile bu uc noktaya yonlendirin.

Kuyruk bellekte tutulur: uygulama kapanirsa bekleyen analizler kaybolur, GitHub'dan
webhook'u yeniden gondermek (Redeliver) gerekir.

### Uc noktalar

| Uc nokta | Aciklama |
|---|---|
| `POST /api/v1/analyses` | Analiz baslatir (**yalnizca `local` profili**) |
| `GET /api/v1/analyses` | Son 50 analiz; her kayitta `findingCount`, `severityCounts`, `categoryCounts`, `model`, `latencyMs`, `errorCode`, `prTitle`, `prAuthor`, `headBranch` |
| `GET /api/v1/analyses/{id}` | Bulgular ve atlanan dosyalar |
| `POST /api/v1/analyses/{id}/rerun` | PR'in guncel commit'ini yeniden analiz eder; `202` ve yeni kaydin `id` degeri. Commit'e daha once yorum yazildiysa ikincisi yazilmaz. `409` zaten suruyor, `502` GitHub okunamadi, `422` dosya yok, `503` kuyruk dolu |
| `GET /api/v1/github/installations` | GitHub App'in kurulum adresi (`installUrl`) ve App'e izin verilmis repolar (`repositories`: `fullName`, `isPrivate`, `htmlUrl`). 30 sn saklanir. App yoksa `appConfigured: false`, GitHub'a ulasilamazsa `error: "github_error"` |

Deneme icin once AI servisini calistirin (`devlens-ai` README, sahte mod), sonra:

```powershell
Invoke-RestMethod http://localhost:8080/api/v1/analyses -Method Post -ContentType "application/json" `
  -InFile examples/sample-analysis.json
```

Analiz basladigi anda `status` alani `RUNNING` olan bir kayit olusur ve sonuc gelince guncellenir.
AI servisi hata verirse `status` `FAILED` olur, nedeni `errorCode` alanindadir. Backend analiz
surerken kapanirsa kayit bir sonraki acilista `FAILED` (`interrupted`) olarak isaretlenir.

## Duzeltme onerisi

Bir bulgu icin duzeltme yalnizca istenince uretilir. Backend dosyayi analiz edilen commit'ten
(`headSha`) GitHub'dan okur, AI servisinin `POST /v1/patch` ucuna gonderir ve donen her edit'in
dosyada tam bir kez eslestigini kendisi de kontrol eder. Uymayan duzeltme `NO_PATCH` olarak saklanir.
Is arka planda calisir; kayit once `RUNNING` olur.

| Uc | Aciklama |
|---|---|
| `POST /api/v1/findings/{findingId}/patch` | Uretimi baslatir, `202` ve `RUNNING` kayit. `409` zaten suruyor, `422` analiz tamamlanmamis, `503` kuyruk dolu |
| `GET /api/v1/findings/{findingId}/patch` | Bulgunun en yeni duzeltmesi, yoksa `404` |
| `GET /api/v1/patches` | Son 50 duzeltme (Patch history) |
| `GET /api/v1/patches/{id}` | Tek duzeltme |
| `POST /api/v1/patches/{id}/approve` | Insan onayi: duzeltmeyi PR'a GitHub onerisi (suggestion) olarak yazar; `approvedBy`, `approvedAt`, `reviewUrl` dolar. `422` hazir degil, `409` zaten yazildi / PR'in yeni commit'i var / PR kapali, `502` GitHub hatasi |
| `GET /api/v1/settings/model` | Analiz ve duzeltmede kullanilan model: `selected` (null = AI servisinin varsayilani), `defaultModel`, `options`; AI servisine ulasilamazsa `error` dolar |
| `PUT /api/v1/settings/model` | `{"model": "..."}` secer, `null` varsayilana dondurur. `422` bilinmeyen model, `503` AI servisine ulasilamadi |

Onayda branch'e commit atilmaz. PR'in diff'inde gorunen satirlara dusen degisiklikler satir onerisi
olur ve GitHub'da "Commit suggestion" ile uygulanir; kalanlar ve yeni test dosyalari inceleme metnine
yazilir. Yazmadan once PR'in acik oldugu ve basinin duzeltmenin uretildigi commit oldugu denetlenir.

`status`: `RUNNING`, `READY` (edit'ler hazir), `NO_PATCH` (`reason` neden), `FAILED` (`errorCode`:
`github_error`, `too_large`, AI hata kodlari, `interrupted`). `stale: true`, ayni PR'in daha yeni bir
commit'i analiz edildigi icin duzeltmenin eski koda ait oldugunu gosterir. Duzeltme PR'a uygulanmaz.

## Sandbox dogrulamasi

Hazir bir duzeltme Docker'da test edilir. Depo duzeltmenin uretildigi commit'ten zip olarak indirilir,
duzeltme uygulanir ve `python -m pytest` calistirilir. Duzeltmeyle yeni bir test geldiyse o test
duzeltilmemis kodda da calistirilir; orada basarisiz olmasi testin hatayi yakaladigini gosterir
(`testCatchesBug`).

Imaj bir kez kurulur:

```powershell
docker build -t devlens-sandbox:1 sandbox
```

Guvenlik sinirlari:
- Testler ag kapali (`--network none`) ve root olmayan bir kullaniciyla calisir.
- Bellek, CPU ve surec sayisi sinirlidir; yetkiler kaldirilir (`--cap-drop ALL`, `no-new-privileges`).
- Sure siniri vardir (`app.sandbox.test-timeout`).
- Klasor baglanmaz; dosyalar `docker cp` ile kopyalanir ve kapsayici is bitince silinir.

Depoda `requirements.txt` varsa paketler ayri bir kapsayicida kurulur. Bu adimda ag aciktir, ama
yalnizca hazir paketlere (`--only-binary=:all:`) izin verilir ve depo kodu calistirilmaz.

Yalnizca Python/pytest desteklenir.

| Uc nokta | Aciklama |
|---|---|
| `POST /api/v1/patches/{id}/validate` | Dogrulamayi baslatir (`202`, kayit `RUNNING`). `422` duzeltme hazir degil, `409` zaten calisiyor, `503` Docker/imaj yok ya da kuyruk dolu. Hata govdesinde `reason` bulunur |
| `GET /api/v1/patches/{id}/validation` | Duzeltmenin en yeni dogrulamasi (`404` hic yok) |
| `GET /api/v1/validations` | Son 50 dogrulama |
| `GET /api/v1/validations/{id}` | Tek dogrulama |

`status`:
- `PASSED`: duzeltilmis kodda testler gecti.
- `FAILED`: en az bir test basarisiz oldu ya da testler toplanamadi (`errorCode: not_collected`).
- `NO_TESTS`: calistirilacak test yok.
- `ERROR`: dogrulama tamamlanamadi. `errorCode` degerleri:
  - `patch_mismatch`: kod degismis
  - `timeout`
  - `github_error`
  - `docker_unavailable`, `container_failed`
  - `too_large`
  - `interrupted`

## GitHub ile giris

`GITHUB_OAUTH_CLIENT_ID` ve `GITHUB_OAUTH_CLIENT_SECRET` doluysa analiz uclari yalnizca
`DEVLENS_ALLOWED_USERS` listesindeki GitHub kullanicilarina acilir. `ping`, saglik uclari ve webhook
(imzasiyla korunur) oturum istemez. Iki deger bos ise yalnizca `local` profilinde her sey aciktir;
baska profilde uygulama acilmaz.

Kurulum (mevcut GitHub App kullanilir):

1. App ayarlarinda **Callback URL**: `http://localhost:5173/api/v1/auth/callback`
2. **Generate a new client secret** ile secret uretin.
3. `.env` icine `Client ID`, secret ve kullanici adlarini yazin, backend'i yeniden baslatin.

| Uc nokta | Aciklama |
|---|---|
| `GET /api/v1/auth/me` | Giris gerekli mi ve kim giris yapmis |
| `GET /api/v1/auth/login/github` | GitHub'a yonlendirir |
| `POST /api/v1/auth/logout` | Oturumu kapatir (CSRF token'i ister) |

Oturum bellekte tutulur; backend yeniden baslarsa yeniden giris gerekir. Giris ayarliyken elle
analiz (`POST /api/v1/analyses`) de oturum ister.

## Local veritabani (Docker)

| | |
|---|---|
| Host / Port | `localhost:5433` |
| Database | `devlens` |
| Kullanici / Sifre | `devlens` / `devlens` |

> Port **5433** secildi, cunku makinenizde kurulu bir PostgreSQL varsa 5432'yi kullaniyor olabilir. Degistirmek icin `.env` icindeki `DB_PORT`'u guncelleyin.

```powershell
docker compose up -d                    # DB'yi baslat
docker compose --profile tools up -d    # DB + pgAdmin (http://localhost:5050)
docker compose down                     # durdur (veri korunur)
docker compose down -v                  # durdur + tum veriyi sil
```

pgAdmin'de sunucu eklerken host olarak `postgres`, port olarak `5432` kullanin (container ici ag).

## Veritabani migration'lari

Sema degisiklikleri **Flyway** ile yapilir; `ddl-auto: validate` oldugu icin Hibernate tablo olusturmaz.

- Dosyalar: `src/main/resources/db/migration`
- Isimlendirme: `V2__create_projects_table.sql`, `V3__add_review_status.sql` ...
- Calismis (push'lanmis) bir migration dosyasini **degistirmeyin**, yeni versiyon ekleyin.

## Paket yapisi

```
com.devlens.backend
├── config/              # CORS vb. konfigurasyonlar
├── common/
│   ├── exception/       # GlobalExceptionHandler (ProblemDetail), ozel exception'lar
│   └── web/             # PingController
└── <feature>/           # Ornek: review/, project/, user/
    ├── controller/
    ├── service/
    ├── repository/
    ├── entity/
    └── dto/
```

Yeni ozellikleri feature bazli paketler halinde ekleyin (`com.devlens.backend.review` gibi).

## Test

```powershell
.\mvnw.cmd verify
```

`DevlensBackendApplicationTests` gercek veritabanina baglanir, bu yuzden once `docker compose up -d` calismali. CI (GitHub Actions) kendi Postgres servisini ayaga kaldirir.

## Konfigurasyon

| Degisken | Varsayilan |
|---|---|
| `DB_HOST` | `localhost` |
| `DB_PORT` | `5433` |
| `DB_NAME` / `DB_USER` / `DB_PASSWORD` | `devlens` |
| `SERVER_PORT` | `8080` |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173` |
| `SPRING_PROFILES_ACTIVE` | `local` |
| `AI_SERVICE_URL` | `http://localhost:8000` |
| `AI_PROVIDER` | `gemini` |
| `AI_READ_TIMEOUT` | `300s` |
| `GITHUB_TOKEN` | bos (yorum yazilamaz) |
| `GITHUB_WEBHOOK_SECRET` | bos (webhook reddedilir) |
