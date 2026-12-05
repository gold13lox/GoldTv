#!/usr/bin/env python3
"""Builds a realistic fake IPTV playlist for the screenshot test (no real provider data).
Streams point at a public test video; movie links are placeholders."""
import random, sys
random.seed(7)
STREAM = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"
out = ["#EXTM3U"]
def ch(name, group, tvg=""):
    out.append(f'#EXTINF:-1 tvg-id="{tvg}" tvg-name="{name}" group-title="{group}",{name}')
    out.append(STREAM)
live = {
 "CA| NEWS": ["CBC News Network","CTV News Channel","Global News","CP24","CPAC","BNN Bloomberg","LCN","RDI","The Weather Network"],
 "CA| SPORTS": ["##### CA SPORTS #####","TSN 1","TSN 2","TSN 3","TSN 4","TSN 5","TSN 1 HD","TSN1 FHD","TSN 1 (Backup)","Sportsnet ONE","Sportsnet East","Sportsnet Ontario","Sportsnet West","Sportsnet Pacific","Sportsnet 360","Sportsnet World","TSN Radio 1050","RDS","RDS 2","TVA Sports","OneSoccer","NHL Network","Golf Channel CA","CAT","ROGERS SUPER SPORTS","Sportsnet NOW 1 (Event Only)","Sportsnet NOW 2 (Event Only)"],
 "CA| ENTERTAINMENT": ["CBC Vancouver","CBC Toronto","CTV Vancouver","CTV Toronto","Global BC","Global Toronto","Citytv Vancouver","CTV2","Showcase","W Network","HGTV Canada","Food Network Canada","Slice","TLC Canada","A&E Canada","Bravo Canada","CTV Comedy","Much","Treehouse","YTV","Family Channel","Discovery Canada","History Canada","Crave 1","Crave 2","Super Channel Fuse","Noovo","ICI Radio-Canada Télé","Télé-Québec","TVA","OMNI 1"],
 "US| NEWS": ["CNN","MSNBC","Fox News","CNBC","Bloomberg","Newsmax","NewsNation","CBS News","ABC News Live","NBC News Now","Weather Channel","C-SPAN"],
 "US| SPORTS": ["---- US SPORTS ----","ESPN","ESPN2","ESPNU","ESPNews","FS1","FS2","NBC Sports","CBS Sports Network","TNT","NFL Network","NFL RedZone","NBA TV","MLB Network","NHL Network US","Golf Channel","Tennis Channel","beIN Sports","UFC Fight Pass","ESPN Deportes","Big Ten Network","SEC Network","ACC Network","MSG","YES Network"],
 "US| ENTERTAINMENT": ["ABC 7 New York","NBC 4 New York","CBS 2 New York","FOX 5 New York","PBS","The CW","AMC","FX","FXX","USA Network","TBS","Comedy Central","Bravo","E!","TLC","HGTV","Food Network","Discovery","History","A&E","Lifetime","Hallmark Channel","Syfy","Paramount Network","MTV","VH1","BET","Nickelodeon","Disney Channel","Cartoon Network","HBO","HBO 2","Showtime","Starz","Cinemax","TCM","Univision","Telemundo"],
 "US| 24/7": ["24/7 South Park","24/7 The Simpsons","24/7 Family Guy","24/7 Seinfeld","24/7 Friends","24/7 The Office"],
 "UK| ENTERTAINMENT": ["BBC One","BBC Two","ITV1","Channel 4","Channel 5","Sky Atlantic","Dave","Gold","E4","Film4"],
 "UK| SPORTS": ["Sky Sports Main Event","Sky Sports Football","Sky Sports Premier League","Sky Sports F1","TNT Sports 1","TNT Sports 2","Eurosport 1"],
 "UK| NEWS": ["BBC News","Sky News","GB News"],
 "IE| IRELAND": ["RTE One","RTE 2","Virgin Media One","TG4"],
 "AR| ARABIC": ["MBC 1","MBC 2","MBC Action","Al Jazeera","Al Arabiya","Rotana Cinema","beIN Sports 1 AR","OSN Movies"],
 "FR| FRANCE": ["TF1","France 2","France 3","Canal+","M6","BFM TV","LCI"],
 "DE| GERMANY": ["Das Erste","ZDF","RTL","ProSieben","Sat.1"],
 "TR| TURKEY": ["TRT 1","Show TV","Kanal D","ATV"],
 "IN| INDIA": ["Star Plus","Zee TV","Sony TV","Colors"],
 "PPV EVENTS": ["PPV 1","PPV 2","PPV 3","UFC 300","WWE Raw"],
}
for g, names in live.items():
    for n in names: ch(n, g, n.lower().replace(" ", "") + ".x")
# bulk so lists are long, like a real playlist
for cc, group in [("AR","AR| ARABIC"),("FR","FR| FRANCE"),("DE","DE| GERMANY"),("TR","TR| TURKEY"),("IN","IN| INDIA"),("ES","ES| SPAIN"),("IT","IT| ITALY"),("PL","PL| POLAND"),("BR","BR| BRAZIL"),("US","US| LOCALS"),("CA","CA| LOCALS")]:
    for i in range(1, 1500):
        ch(f"{cc}: Channel {i}" + (" HD" if i % 3 == 0 else ""), group)
en = ["The Shawshank Redemption (1994)","The Godfather (1972)","The Dark Knight (2008)","Pulp Fiction (1994)","Forrest Gump (1994)","Inception (2010)","Fight Club (1999)","The Matrix (1999)","Goodfellas (1990)","Interstellar (2014)","Gladiator (2000)","Jurassic Park (1993)","Back to the Future (1985)","The Lion King (1994)","Spider-Man: No Way Home (2021)","Top Gun: Maverick (2022)","Oppenheimer (2023)","Barbie (2023)","Dune (2021)","Home Alone (1990)","Elf (2003)","Die Hard (1988)","Jaws (1975)","Alien (1979)","The Big Lebowski (1998)","Superbad (2007)","Mad Max: Fury Road (2015)","Parasite (2019)","Spirited Away (2001)","Amelie (2001)"]
ar = ["فيلم الممر","فيلم الفيل الأزرق","فيلم ولاد رزق","فيلم كيرة والجن","فيلم الجزيرة","فيلم تيتو","فيلم إبراهيم الأبيض","فيلم الكنز"]
def mv(name, group, i):
    out.append(f'#EXTINF:-1 tvg-name="{name}" group-title="{group}",{name}')
    out.append(f"http://127.0.0.1:8000/movie/u/p/{i}.mp4")
i = 0
for rep in range(40):
    for n in ar:
        i += 1; mv(f"AR| {n} {rep+1}", "AR | ARABIC MOVIES", i)
for rep in range(12):
    for n in en:
        i += 1; mv(("EN| " if rep % 2 == 0 else "") + n + ("" if rep == 0 else f" [{rep}]"), "EN | MOVIES" if rep % 3 else "NETFLIX MOVIES", i)
for cc, word in [("TR","Film"),("IN","Movie"),("FR","Film"),("DE","Film")]:
    for k in range(9000):
        i += 1; mv(f"{cc}| {word} {k+1}", f"{cc} | MOVIES", i)
for s in ["Breaking Bad","The Office","Game of Thrones","Stranger Things","South Park"]:
    for e in range(1, 9):
        i += 1
        out.append(f'#EXTINF:-1 tvg-name="{s} S01 E{e:02d}" group-title="EN | SERIES",{s} S01 E{e:02d}')
        out.append(f"http://127.0.0.1:8000/series/u/p/{i}.mkv")
open(sys.argv[1], "w", encoding="utf-8").write("\n".join(out) + "\n")
print(len(out) // 2, "entries")
