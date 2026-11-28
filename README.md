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
