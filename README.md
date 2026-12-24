# Trakorama za Android TV

(prej Domyos Trail; stran in APK se zdaj imenujeta `trakorama.html` in `trakorama.apk`; repozitorij in paket aplikacije sta ostala `domyos-trail`, da se nova različica namesti čez staro in podatki ostanejo)

**Prehod s starega imena:** na GitHubu naloži `trakorama.html` in staro `domyos-trail.html` izbriši (gradnja sicer vzame novo, staro pa le, če nove ni). Zamenjaj tudi `.github/workflows/build-apk.yml`. APK se zdaj objavi kot `trakorama.apk`, zato na TV v aplikaciji Downloader popravi povezavo (konec `…/download/trakorama.apk`).

Aplikacija (APK) za Android TV, zgrajena iz `trakorama.html`. Gradi jo GitHub v oblaku, zato Android Studio ni potreben.

## Kaj je v projektu

| Datoteka | Kaj dela |
|---|---|
| `trakorama.html` | tvoja aplikacija; ob vsaki gradnji gre v APK |
| `app/src/main/assets/www/android-bridge.js` | na strani doda Bluetooth in govor, ki ju Androidov vgrajeni brskalnik nima |
| `app/src/main/java/.../MainActivity.java` | celozaslonski prikaz, zaslon ne ugasne, izbira datotek, tipka Nazaj |
| `app/src/main/java/.../BleBridge.java` | povezava s stezo in merilnikom utripa prek Androidovega Bluetootha |
| `app/src/main/java/.../TtsBridge.java` | glasovna obvestila prek Androidovega govora |
| `.github/workflows/build-apk.yml` | samodejna gradnja na GitHubu |
| `app/domyos-trail.jks` | podpisni ključ (vedno isti, da se posodobitve namestijo čez staro različico) |

## 1. Naloži projekt na GitHub

1. Na GitHubu ustvari nov repozitorij, npr. `domyos-trail` (**Public**, da lahko APK preneseš neposredno na TV).
2. Na strani praznega repozitorija klikni **uploading an existing file**.
3. Razširi ZIP in v okno povleci **vso vsebino** mape `domyos-trail-android`, tudi skrito mapo `.github`.
   - Mac: v Finderju skrite datoteke pokažeš s **Cmd + Shift + .** (pika).
4. Spodaj klikni **Commit changes**.

## 2. Počakaj na gradnjo

1. Odpri zavihek **Actions**. Če te vpraša, potrdi, da se delovni postopki smejo izvajati.
2. Gradnja »Zgradi APK« traja približno 3–6 minut. Ko je zelena kljukica, je APK pripravljen.
3. Če gradnja ne uspe (rdeč križ): odpri jo, klikni na korak z napako in mi pošlji zadnjih 30 vrstic.

## 3. Namesti na televizor

**Najlažje z aplikacijo Downloader** (brezplačna, v trgovini Google Play na TV):

1. Namesti **Downloader** (AFTVnews) in mu v nastavitvah TV dovoli nameščanje neznanih aplikacij.
2. V Downloader vpiši:
   `https://github.com/TVOJE-UPORABNISKO-IME/domyos-trail/releases/latest/download/trakorama.apk`
3. Potrdi namestitev. Aplikacija se pojavi med aplikacijami na TV kot **Trakorama**.

Druga možnost: na računalniku odpri **Releases → latest → trakorama.apk**, ga prenesi na USB ključek in namesti z upraviteljem datotek na TV.

## Podprte steze

- **Domyos** s starejšim protokolom (npr. T540C, T900C).
- **Steze s standardom FTMS** (Bluetooth Fitness Machine Service), npr. novejše Domyos in mnoge druge znamke. Aplikacija protokol prepozna sama in si ga zapomni.

## 4. Prvi zagon

- Ob iskanju steze dovoli **Naprave v bližini / Bluetooth**.
- Na Androidu 11 ali starejšem mora biti za iskanje Bluetooth naprav vklopljena **lokacija** (zahteva Androida, aplikacija lokacije ne uporablja).
- Steza ne sme biti hkrati povezana z drugo aplikacijo (npr. Domyos E-Connected ali QZ).

## Posodobitve

**Samo stran (HTML), brez nove namestitve:** novi `trakorama.html` kopiraj na USB ključek ali v mapo na TV. V aplikaciji na dnu nastavitev v razdelku **Aplikacija za Android** klikni **Naloži novo različico strani (HTML)** in izberi datoteko. Stran se takoj znova naloži; nastavitve, poti in zgodovina ostanejo. Z gumbom **Vrni vgrajeno različico** se vrneš na stran, ki je v APK-ju.

**Cela aplikacija (APK):** ko spremeniš `trakorama.html` ali Androidov del, ga na GitHubu zamenjaš (**Add file → Upload files**) in potrdiš. Gradnja steče sama. Novo različico namestiš čez staro po istem postopku; podatki ostanejo. Ob novi različici APK ima prednost vgrajena stran (prej naložena se pozabi, ker je vgrajena verjetno novejša).

## Dobro je vedeti

- Jezik (angleščina ali slovenščina) izbereš zgoraj desno v nastavitvah; privzeta je angleščina, privzet je temni način.
- Aplikacija ima svoje shranjevanje, ločeno od brskalnika. Zgodovino preneseš z **Varnostna kopija → Shrani varnostno kopijo** (v brskalniku) in **Obnovi iz kopije** (v aplikaciji).
- Izvoz TCX in varnostna kopija se v aplikaciji shranita v **Prenosi/Trakorama**; z gumbom **Deli** datoteko pošlješ npr. v Strava ali Garmin Connect, s **Shrani kot** pa na USB ključek.
- Zemljevid deluje s ploščicami OpenStreetMap (potrebna je internetna povezava).
- Slovenski glas je odvisen od govornega mehanizma na TV; če slovenščine nima, govori v privzetem jeziku.
- Aplikacija si zapomni izbrani video (samo naslov datoteke, video se ne kopira). Shranjena pot se naloži v celoti, dokler video ostane na istem mestu in je USB ključek vtaknjen; sicer te vpraša, da ga izbereš znova.
- Če ob izbiri videa namesto sistemskega izbirnika vidiš preprost seznam map, je to vgrajeni izbirnik aplikacije (na nekaterih TV sistemskega ni).
- Podpisni ključ je v repozitoriju. Za osebno uporabo je to v redu; kdor bi imel tvoj repozitorij, bi lahko zgradil aplikacijo, ki se namesti čez tvojo.

Licenca: GPL-3.0 (protokol steze je povzet po projektu qdomyos-zwift).
