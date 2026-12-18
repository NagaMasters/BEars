# BWAListen sul NAS

1. Copia questa cartella in `/volume1/docker/bwalisten`.
2. Da SSH:

       cd /volume1/docker/bwalisten
       sudo docker compose up -d --build
       sudo docker logs -f bwalisten

3. Al primo avvio scarica il modello. Quando compare `Pronto sulla porta 8765`, copia il token.
4. Nell'app: Impostazioni › Trascrizione › NAS, indirizzo `http://IP-DEL-NAS:8765`, token, «Prova connessione».

Non aprire la porta 8765 su Internet: fuori casa usa Tailscale.
Il modello viene tolto dalla RAM dopo 10 minuti senza richieste.
