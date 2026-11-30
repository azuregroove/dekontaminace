<p align="center"><img src="screenshots/ikona.png" width="128" alt="Ikona Dekontaminace"></p>

# Dekontaminace

Vlastní čisticí aplikace pro Android, psaná pro Google Pixel 9a s Androidem 17. Uklízí víc než běžné čističe: cache všech aplikací najednou, velké a duplicitní soubory i složky v `Android/data` a `Android/obb`, kam se běžná aplikace nedostane. Všechno bez rootu, s pomocí aplikace [Shizuku](https://shizuku.rikka.app/).

Rozhraní je laděné jako palubní konzole hvězdné lodi: černé pozadí, barevné segmenty, smyšlené palubní údaje a hvězdné datum. Je to vlastní provedení, bez cizích log a chráněných názvů.

<p align="center">
  <img src="screenshots/mustek.png" width="300" alt="Můstek">
  <img src="screenshots/sklad.png" width="300" alt="Sklad">
</p>

## Moduly

| Modul | Co dělá |
|---|---|
| **01 Velení** (přehled) | Přehled: stav Shizuku a jeho autostartu, volné místo, rozdělení úložiště, hlášení ze všech modulů (poslední úklid, plné koše, zbytky po odinstalovaných aplikacích), aplikace s největší cache a největší žrouti místa. |
| **02 Údržba** (cache) | Cache aplikací: přehled podle velikosti a hromadné uvolnění cache všech aplikací (`pm trim-caches` přes Shizuku). Po jedné aplikaci Android shellu mazat cache nedovolí. |
| **03 Sklad** (soubory) | Soubory ve sdíleném úložišti: velké soubory, duplicity podle obsahu (SHA-256), staré screenshoty, nahrávky a stažené soubory, instalační APK, prázdné složky. Mazání přes vlastní koš. |
| **04 Náklad** (data) | `Android/data` a `Android/obb` přes Shizuku: velikost složek po aplikacích, zbytky po odinstalovaných aplikacích, procházení stromem složek, přesun do koše s obnovou. |
| **05 Rozkazy** (plány) | Plánovaný úklid na pozadí (WorkManager): hromadná cache denně nebo týdně, se souhrnem v oznámení. |
| **06 Deník** (historie) | Historie všech akcí za 90 dní s grafem po dnech (7, 30, 90 dní). |
| **07 Spojení** (síť) | Spotřeba dat po aplikacích, Wi-Fi a mobilní data zvlášť (dnes, 7 dní, fakturační období), okamžitá rychlost, graf po dnech, žebříček žroutů dat a hlídání limitu tarifu. Kontakty: s kým která aplikace právě mluví (IP, vlastník sítě, k čemu port slouží) a deník kontaktů za 7 dní, přes Shizuku. Sledování i se zhasnutou obrazovkou (15 min, 1 h, 8 h). Výstrahy: nová síť po učící době, tichá aplikace, dlouho nepoužívaná aplikace, velký přenos na pozadí, neobvyklý objem a podezřelý port. Bez VPN, nic neopouští telefon, obsah komunikace aplikace nevidí. |

Vedle čísla segmentu v bočnici je malá nápověda, co modul dělá (přehled, cache, soubory, data, plány, historie, síť).

## Historie verzí

- **1.3**: nový modul 07 Spojení (spotřeba dat, kontakty aplikací s offline databází vlastníků sítí, sledování na pozadí, výstrahy), nové názvy modulů s nápovědou (Můstek je teď Velení, Filtry jsou Údržba). APK kvůli databázi sítí vyrostlo na zhruba 8 MB.
- **1.2**: autostart Shizuku po restartu telefonu (panel na Můstku, vyžaduje Shizuku 13.6.0+ a Android 13+), „volno“ přímo za údajem o volném místě.
- **1.1**: release sestavení s vlastním podpisem a optimalizací R8 (APK zhruba 2,5 MB místo 31 MB), smyšlené palubní údaje seskupené podle oddělení, z Filtrů odebráno mazání vnější cache po jedné (na telefonu prakticky žádná nebyla).
- **1.0**: první verze (ladicí sestavení).

## Bezpečnost

- Nic se nemaže naslepo. Vždy je vidět co, kolik a jak velké, a akce se potvrzuje.
- Soubory i složky z `Android/data` jdou nejdřív do koše a 7 dní je lze obnovit na původní místo.
- V `Android/data` se přesouvá jen obsah složky aplikace, nikdy složka sama (jinak by k ní aplikace mohla ztratit přístup).
- Plánované rozkazy smí samy dělat jen bezpečné nebo vratné věci.
- Data aplikací (přihlášení, postup ve hrách) aplikace nemaže vůbec.

## Instalace

1. Stáhni APK z [Releases](https://github.com/azuregroove/dekontaminace/releases).
2. Na telefonu povol instalaci z tohoto zdroje a APK nainstaluj.
3. Nainstaluj a spusť [Shizuku](https://shizuku.rikka.app/) přes bezdrátové ladění. Od Shizuku 13.6.0 se na Androidu 13+ po restartu spouští samo: ve Velení stačí v panelu Autostart ťuknout na **Povolit autostart** (udělí Shizuku oprávnění zapnout si bezdrátové ladění) a telefon musí po startu chytit Wi-Fi, kde je ladění povolené.
4. V Dekontaminaci povol přístup k Shizuku. Ostatní oprávnění (údaje o využití, přístup ke všem souborům) jde udělit přímo z aplikace.

Požadavky: Android 11 (API 30) nebo novější, Shizuku 13 nebo novější. Od verze 1.1 je APK release sestavení podepsané vlastním klíčem. Kdo má nainstalovanou ladicí verzi 1.0, musí ji nejdřív odinstalovat (jiný podpis), přijde tím o deník, nastavení rozkazů a koš nákladu.

## Sestavení ze zdrojáků

Potřeba je Android Studio (testováno s AGP 9.4, Kotlin 2.2, Compose BOM 2026.02).

```powershell
.\gradlew installDebug   # ladicí verze do připojeného telefonu
.\gradlew assembleRelease # release (R8), podepíše se, když existuje keystore.properties
.\gradlew test           # unit testy (JUnit 4)
```

Podepisování release: v kořeni projektu soubor `keystore.properties` (je v `.gitignore`) s klíči `storeFile`, `storePassword`, `keyAlias`, `keyPassword`. Bez něj se release sestaví nepodepsaný.

Cesta k projektu nesmí obsahovat diakritiku, jinak selže kompilace AIDL.

## Struktura

```
app/src/main/java/cz/radek/dekontaminace/
├── MainActivity.kt, *ViewModel.kt   rám aplikace a stav modulů
├── shizuku/                         spojení se Shizuku (UserService přes AIDL)
├── data/                            statistiky úložiště, formátování
├── files/                           sken souborů, duplicity, koš
├── cargo/                           Android/data a obb, koš nákladu (skripty pro shell)
├── rules/                           plánované rozkazy (WorkManager)
├── history/                         deník akcí
├── net/                             Spojení: spotřeba dat, kontakty, databáze sítí, výstrahy, sledování
└── ui/                              obrazovky modulů a konzolový rám
app/src/test/                        unit testy
tools/build_asn.py                   výroba databáze vlastníků sítí (assets/asn.bin.gz)
```

## Písma a licence

Kód aplikace je pod licencí [MIT](LICENSE): smíš ho volně používat, upravovat i šířit, jen ponech upozornění o autorských právech. Bez záruky, používáš na vlastní riziko.

Písma [Audiowide](https://fonts.google.com/specimen/Audiowide) a [Chakra Petch](https://fonts.google.com/specimen/Chakra+Petch) mají vlastní licenci SIL Open Font License 1.1, texty licencí jsou ve složce [`licenses`](licenses).

Databáze vlastníků sítí (`app/src/main/assets/asn.bin.gz`) je vyrobená z [origin-asn](https://github.com/sapics/ip-location-db) projektu ip-location-db, který ji uvolňuje pod licencí [PDDL 1.0](https://opendatacommons.org/licenses/pddl/1-0/) (volné užití). Novou verzi vyrobí `tools/build_asn.py`.
