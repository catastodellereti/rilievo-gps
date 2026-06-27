# SonarMite BTX + GNSS — Acquisizione batimetrica (v0.6)

App Android (Java) per rilievi batimetrici che acquisisce in contemporanea:

1. **SonarMite BTX** via Bluetooth SPP → profondità, QA, batteria
2. **Rover Trimble SPS882** via Bluetooth SPP → NMEA (GGA/GST/RMC/VTG)
3. **NTRIP caster** (SPS852 in rete locale) via TCP → correzioni CMRx, inoltrate
   byte-per-byte al rover via Bluetooth

Lo smartphone è l'unico acquisitore. Le coordinate vengono mantenute in WGS84/ETRS89
e convertite anche in EPSG:25832. Per la quota l'app usa solo quota
**ellissoidica**: non usa né esporta la quota ortometrica come quota valida.

## Novità v0.6

Rispetto alla v0.5 (monolitica in un solo `MainActivity`), questa versione è
**modulare** e orientata al campo:

**Architettura (package separati)**
- `parser/SonarMiteParser` — parsing formato "Old" SonarMite
- `parser/NmeaParser` — parsing NMEA con validazione checksum, stateful e thread-safe
- `bt/BtSppLink` — link Bluetooth SPP riusabile (sonar e rover)
- `net/NtripClient` — client NTRIP v1/HTTP1.0 (compatibile caster Trimble)
- `log/SurveyLogger` — logging CSV su thread dedicato
- `model/` — `SonarReading`, `GnssFix`
- `util/Prefs` — persistenza impostazioni
- `ui/DepthGraphView` — grafico ecoscandaglio
- `SurveyForegroundService` — servizio in foreground per non interrompere l'acquisizione

**Affidabilità connessione**
- Catena di fallback all'apertura del socket BT: secure → insecure →
  reflection `createRfcommSocket(1)`. È la causa numero uno di mancate
  connessioni sui moduli SPP.
- Auto-riconnessione con backoff su sonar, rover e NTRIP.
- Indicazione di "dato vecchio" (staleness) se sonar o GGA non aggiornano da >3 s.

**Operatività sul campo**
- HUD grande: profondità, chip fix colorato (verde=RTK Fix, ambra=Float,
  blu=DGPS, arancio=autonomo), quota fondale provvisoria, posizione, età dati.
- Foreground service + wakelock + "tieni schermo acceso" opzionale.
- Registrazione con contatore record, marcatura punti (es. bar-check) e
  filtro opzionale "solo fix RTK".
- Invio GGA upstream al caster opzionale (per caster VRS).
- Impostazioni NTRIP/offset/MAC dispositivi memorizzate fra le sessioni.

**Design**
- Material 3 dark "operativo", leggibile in esterna.

## Calcolo quota fondale (provvisoria)

```
quota_fondale_ellissoidica = quota_ellissoidica_GNSS − offset_antenna_trasduttore − profondità_sonar
```

È marcata **provvisoria** per l'offset antenna-trasduttore e per la configurazione
del sistema GNSS. Con GGA standard la quota ellissoidica viene ricostruita come
`h = campo 9 GGA + campo 11 GGA`. Il campo 9 da solo non viene usato come quota valida.

## NTRIP

- Mountpoint corretto: **CMRx** (non SPS852).
- Richiesta `GET /CMRx HTTP/1.0`, accetta `ICY 200 OK` o `HTTP 200 OK`.
- Se riceve `SOURCETABLE 200 OK` segnala mountpoint probabilmente errato e si ferma.
- Default precompilati: host `192.168.1.20`, porta `2101`, mount `CMRx`.

## CSV

Header completo con: seq, event, timestamp, ISO UTC, profondità/QA/batteria
sonar, UTC/data GPS, lat/lon, EPSG:25832, quota ellissoidica, fix quality + testo,
satelliti, HDOP, sigma da GST, offset, quota fondale, e tutte le raw
(sonar/GGA/GST/RMC/VTG). Salvataggio in
`Android/data/it.videoispezioni.sonarmitebtx/files/Documents/`.

## Acquisizione punti GPS (EPSG:25832)

Dal menu in alto a destra ("Acquisizione punti GPS") si apre una schermata
dedicata al rilievo topografico di punti con il solo rover (indipendente dal
sonar). Mostra in tempo reale:

- Est/Nord proiettati su **EPSG:25832** (ETRS89 / UTM 32N);
- quota ellissoidica GNSS;
- chip fix colorato e numero satelliti;
- **errore in piano (sigma H)** e **in quota (sigma V)** ricavati dalla frase
  GST, con colore-soglia (verde/ambra/rosso).

Acquisizione con **media di N epoche** (default 5; 1 = istantaneo) e filtro
"solo fix RTK". Per ogni punto salva su un CSV dedicato
(`punti_yyyyMMdd_HHmmss.csv`) sia Est/Nord/quota ellissoidica sia lat/lon, fix,
sigma H, sigma V, numero epoche e deviazioni standard dei campioni.
Esportazione via "Condividi CSV".

### Note importanti su proiezione, datum e quota

- La proiezione geografica->UTM e' **solo matematica** (formule di Snyder,
  ellissoide GRS80 ~ WGS84; verificata a 0,3 mm da pyproj). Nessuna
  trasformazione di datum: coerente con la scelta di non manipolare il dato.
- Il **datum** del risultato e' quello con cui e' inizializzata la base: se la
  base SPS852 lavora in ETRF2000/RDN2008 il risultato e' corretto per
  EPSG:25832. Se invece fornisse WGS84/ITRF "puro", in Italia ci sarebbe uno
  scarto sistematico di ~0,5-0,8 m (deriva ETRS89 vs ITRF). La GGA non
  dichiara il datum, quindi va saputo come e' impostato il sistema GNSS.
- La **quota** salvata è solo ellissoidica. Con GGA standard l'app ricostruisce
  `h = H + N`, dove `H` è il campo 9 GGA e `N` è il campo 11 GGA. Se la
  separazione geoidica manca, la quota ellissoidica viene lasciata vuota invece
  di usare un fallback ortometrico.

### Come si vede l'arrivo delle correzioni

Le correzioni NTRIP (CMRx) sono inoltrate al rover, che le applica
internamente. L'app non mostra le correzioni in se', ma il loro **effetto**:
il chip fix passa a DGPS->Float->**RTK Fix** (verde), i contatori NTRIP
(RX / ->rover) salgono, e sigma H / sigma V scendono tipicamente a pochi
centimetri o meno.

## Build

- Android Studio, AGP 8.7.3, compileSdk 35, minSdk 23, Java 17.
- Aprire la cartella e fare *Sync* + *Run*.

## Limiti onesti / prossimi passi

- L'I/O Bluetooth e NTRIP gira ancora orchestrato dall'`Activity`: il
  foreground service riduce ma non azzera il rischio di kill in background. Il
  passo successivo naturale è spostare le connessioni dentro al service e
  far osservare lo stato all'Activity.
- Non compilabile/testabile fuori da Android Studio: verificare su dispositivo
  reale con il SonarMite e il rover.
- Lo `Spinner` usa i layout standard Android; su tema scuro il testo a tendina
  può risultare poco contrastato (cosmetico).

## v0.6.2 - correzioni dati di rilievo

Correzioni applicate rispetto alla v0.6:

- Reset completo dello stato GNSS quando il rover viene riconnesso o disconnesso.
- Blocco del logging in modalità "solo RTK" se la GGA non è fresca (soglia 3 s).
- La quota fondale provvisoria viene mostrata/loggata solo con GGA fresca.
- CSV batimetrico arricchito con `sonar_age_ms`, `gga_age_ms`, velocità/rotta da RMC/VTG, byte NTRIP ricevuti/inoltrati e motivo della quota fondale provvisoria.
- Client NTRIP più compatibile con caster v1 vecchi: accetta anche `ICY 200 OK` a riga singola senza aspettare per forza `CRLF CRLF`.
- Checksum NMEA più severa: assente accettata, presente valida accettata, presente errata/malformata scartata.
- Chiusura esplicita dei socket Bluetooth falliti durante i fallback secure/insecure/reflection.
- Cattura punti GNSS protetta da GGA stale: non avvia e non raccoglie epoche con posizione vecchia.

Nota: la quota fondale resta marcata come provvisoria perché dipende dal datum/geoide e dalla configurazione della quota NMEA del ricevitore.

## v0.7 - Ristrutturazione schermate

Questa versione riorganizza l'app in una singola `MainActivity` con navigazione interna sempre raggiungibile:

- **Home**: griglia iniziale con GPS, Sonar, Batimetria, LOG, Esporta.
- **GPS**: mappa offline bianca, punti GPS in EPSG:25832, coordinate X/Y e quota ellissoidica `h = H + N` ricavata dalla GGA quando sono presenti quota GGA e separazione geoidica. Configurazione rover SPS882 e NTRIP/RTK.
- **Sonar**: grafico SonarMite, profondità, QA, batteria, connessione Bluetooth sonar e comandi base.
- **Batimetria**: mappa offline dei punti batimetrici con etichetta quota antenna ellissoidica e quota fondale provvisoria, più pannello di acquisizione/log.
- **LOG**: console grezza sonar e NMEA.
- **Esporta**: condivisione dell'ultimo CSV tramite FileProvider Android.

Le connessioni Bluetooth/NTRIP non vengono chiuse quando si passa da una scheda all'altra perché le sezioni sono viste della stessa Activity. La chiusura avviene solo alla distruzione dell'Activity o tramite i pulsanti di disconnessione.

### CSV principale

Il CSV del rilievo include ora anche:

- `epsg`, `easting_m`, `northing_m` per EPSG:25832 / UTM 32N;
- `height_ellipsoid_m`, unica quota GNSS esportata;
- `bottom_ellipsoid_m`, calcolata come `h_ellissoidica - offset_antenna_trasduttore - profondità_sonar`;
- raw sonar e raw NMEA GGA/GST/RMC/VTG.

Nota: la proiezione EPSG:25832 è una proiezione UTM zona 32 su ellissoide GRS80. Non viene applicata una trasformazione di datum: la coerenza metrica dipende dal datum con cui la base/rover sono inizializzati. La quota visualizzata/esportata resta ellissoidica.

## v0.7.1 - Bottom navigation e auto-fit mappa

- Sostituita la vecchia barra inferiore a pulsanti/scroll con una `BottomNavigationView` compatta a 5 sezioni: GPS, Sonar, Batim., LOG, Export.
- La bottom navigation compare nelle schermate operative e non usa più scroll orizzontale, quindi non deve uscire dallo schermo.
- La mappa offline EPSG:25832 mantiene la vista in auto-fit sull'estensione di tutti i punti acquisiti e mostra l'ampiezza E/N della vista.
- Se i punti sono molto lontani tra loro, vengono mostrati tutti, ma i dettagli locali risultano più compressi: in una versione successiva si potrà aggiungere zoom/pan manuale o modalità “segui ultimo punto”.

## v0.7.2 - Zoom manuale sulle mappe

- Le mappe GPS e Batimetria supportano ora **pinch-to-zoom con due dita**.
- È possibile fare **pan con un dito** per spostarsi nella vista ingrandita.
- Quando l'utente fa zoom o pan, la mappa passa da `Auto-fit` a `Manuale` e non ricentra automaticamente mentre arrivano nuovi punti.
- Aggiunto il pulsante **Auto-fit** nelle schermate GPS e Batimetria per tornare alla vista completa di tutti i punti acquisiti.
- Il disegno scarta i punti fuori vista quando si è molto ingranditi, così la mappa resta più leggibile.
