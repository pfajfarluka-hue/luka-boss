# Luka Boss — Galaxy Watch kolesarska aplikacija

Prava Wear OS aplikacija za Galaxy Watch 6 Classic. Ni spletna stran in nima prijave, oglasa ali oblaka.

## Kaj naredi prva verzija

- `ZAČNI`, `PAVZA`, `NADALJUJ`, `KONČAJ IN SHRANI`
- GPS status, trenutna hitrost, razdalja, čas in pulz
- Beleženje ostane aktivno v ospredju tudi, ko zaslon ure ugasne
- Zaključene ture so shranjene lokalno na uri v seznamu **MOJE TURE**
- Brez računa, brez nalaganja podatkov na splet in brez sledenja tretjih oseb

## Kaj še ni narejeno

To je samostojna aplikacija za uro. Še ne pošilja tur v obstoječo spletno aplikacijo na telefonu, zato se njen zemljevid in zgodovina ne moreta samodejno prikazati na telefonu. Za to potrebujemo naslednji korak: pravo Android spremljevalno aplikacijo, ki bo od ure po Bluetoothu sprejela shranjeno GPS sled in jo pokazala na telefonu.

## Kako nastane APK

1. Odpri ta projekt v Android Studio (JDK 17, Android SDK 35).
2. Izberi priklopljeno Galaxy Watch 6 Classic oziroma jo poveži z brezžičnim odpravljanjem napak.
3. Pritisni **Run**. Android Studio zgradi in namesti `wearApp-debug.apk` neposredno na uro.

Ob vsakem potisku na `main` GitHub Actions tudi sestavi debug APK. V GitHubu ga najdeš pod **Actions → Build Wear OS APK → Artifacts**.

## Pomembno na uri

Ob prvem zagonu dovoli lokacijo, telesne senzorje/pulz, fizično aktivnost in obvestila. Pred začetkom naj bo v sistemskih nastavitvah ure vklopljena lokacija.

## Tehnično

- Kotlin + Jetpack Compose for Wear OS
- `Health Services ExerciseClient` z `ExerciseType.BIKING`
- foreground service z dovoljenji `health|location`
- cilja Wear OS 3+; Galaxy Watch 6 Classic ima Wear OS 4
