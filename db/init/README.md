Bu klasordeki `.sql` / `.sh` dosyalari Postgres container'i **ilk kez** (bos volume ile) olusturuldugunda bir kez calisir.

Tablo/sema degisiklikleri icin burayi degil, `src/main/resources/db/migration` altindaki Flyway migration'larini kullanin.
