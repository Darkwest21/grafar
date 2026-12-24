# Grafář – první verze (návod)

## Co umí
- Seznam: krypto, akcie, ETF, kovy (zlato, stříbro), záložky podle typu.
- Volba měny nahoře: CZK, EUR, USD, GBP, PLN, CHF (přepočet kurzem ECB přes Frankfurter).
- Klepnutím na položku: graf 1D / 1T / 1M / 3M / 1R / 5R, zadání množství → portfolio nahoře.
- Tlačítko + : hledání a přidání krypta, akcie nebo ETF.
- Režim pro widget: adresa s `#widget` na konci (kompaktní seznam, obnova à 5 min).

## Klíče (zdarma)
- Akcie a ETF: Twelve Data → registrace na twelvedata.com, klíč vložit do ⚙ Nastavení.
- Krypto a kovy fungují i bez klíče (CoinGecko). Demo klíč CoinGecko je nepovinný.
- Klíče se ukládají jen v tvém prohlížeči.

## Omezení (vím jistě / odhad)
- Zlato a stříbro bez placeného zdroje = tokeny PAXG a KAG. Cena je přibližná, ne oficiální.
- Twelve Data zdarma: 8 dotazů/min, 800/den. Evropské burzy zdarma spíš ne (neověřeno).
- CoinGecko bez placení: historie max. 1 rok, takže 5R u krypta ukáže 1 rok.
- Historie v grafu je přepočtená dnešním kurzem měny.

## Do telefonu
1. Apka musí běžet na webové adrese (https). Stránky claude.ai to neumí, protože blokují stahování cen z cizích serverů.
2. Otevři adresu v Chrome na Motorole → menu ⋮ → „Přidat na plochu“ / „Nainstalovat aplikaci“.
3. Widget: viz poznámka ve vlákně (opravdový widget Androidu potřebuje malou nativní aplikaci).

## Verze
Jedno celé číslo všude: v appce, v „Co je nového“, v názvu vydání na GitHubu i v Androidu. Nikdy 0.14, 1.12 ani 1.0.22.
Číslo se píše jen jednou, jako první položka `CHLOG` v `index.html`. Každé vydání = o 1 víc než poslední, jinak `tools/verze.py` sestavení zastaví.
Vydání se jmenuje „Název číslo“ (třeba „Stromář 22“), značka je `apk-číslo`.
