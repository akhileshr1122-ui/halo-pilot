import json,urllib.request,urllib.parse,time
UA={'User-Agent':'HaloPilotFilmList/1.0 (https://github.com/akhileshr1122-ui/halo-pilot)','Accept':'application/sparql-results+json'}
log=open('log.txt','w');out={}
def q(name,s):
    for i in range(4):
        try:
            r=json.load(urllib.request.urlopen(urllib.request.Request('https://query.wikidata.org/sparql?query='+urllib.parse.quote(s),headers=UA),timeout=90))['results']['bindings']
            for b in r:
                k=b['f']['value'].rsplit('/',1)[1];out[k]=(b['l']['value'],b['y']['value'],b['n']['value'],name.split()[0])
            print(name,len(r),file=log,flush=True);time.sleep(2);return
        except Exception as e: print(name,i,str(e)[:100],file=log,flush=True);time.sleep(15*(i+1))
def films(name,lang,a,b,n): q('%s %d'%(name,a),'SELECT ?f ?l (MIN(YEAR(?d)) AS ?y) (SAMPLE(?s) AS ?n) WHERE { VALUES ?c { wd:Q11424 wd:Q229390 wd:Q202866 wd:Q29168811 wd:Q20650540 wd:Q506240 wd:Q645928 wd:Q130232 wd:Q157443 wd:Q2484376 wd:Q319221 wd:Q1033891 wd:Q200092 wd:Q188473 wd:Q959790 wd:Q24869 wd:Q31235 } ?f wdt:P31 ?c; wdt:P364 wd:%s; wdt:P577 ?d; wikibase:sitelinks ?s; rdfs:label ?l. FILTER(LANG(?l)="en" && ?s>=%d && YEAR(?d)>=%d && YEAR(?d)<=%d) } GROUP BY ?f ?l'%(lang,n,a,b))
for name,lang,n in(('te','Q8097',2),('hi','Q1568',3),('ta','Q5885',3),('ml','Q36236',3),('kn','Q33673',4)):
    for a in range(1985,2027,7): films(name,lang,a,a+6,n)
for a in range(1970,2027,4): films('en','Q1860',a,a+3,22 if a<2018 else 16)
for lang in('Q1860','Q1568','Q8097','Q5146','Q1321','Q5287','Q9176','Q188','Q150'):
    q('tv '+lang,'SELECT ?f ?l (MIN(YEAR(?d)) AS ?y) (SAMPLE(?s) AS ?n) WHERE { VALUES ?c { wd:Q5398426 wd:Q1259759 wd:Q526877 wd:Q63952888 wd:Q581714 } ?f wdt:P31 ?c; wdt:P364 wd:%s; wdt:P580 ?d; wikibase:sitelinks ?s; rdfs:label ?l. FILTER(LANG(?l)="en" && ?s>=%d && YEAR(?d)>=1985) } GROUP BY ?f ?l'%(lang,25 if lang=='Q1860' else 5 if lang in('Q1568','Q8097') else 30))
q('zz look','SELECT ?f ?l (GROUP_CONCAT(DISTINCT STR(?c);separator=" ") AS ?y) (0 AS ?n) WHERE { VALUES ?l { "Oppenheimer"@en "Avatar"@en "Inception"@en "Kantara"@en "Animal"@en } ?f rdfs:label ?l; wdt:P31 ?c; wdt:P577 []. } GROUP BY ?f ?l')
for k in [k for k,v in out.items() if v[3]=='zz']: print(k,out.pop(k),file=log)
with open('films.tsv','w') as f:
    for l,y,n,k in sorted(out.values(),key=lambda x:-int(x[2])): f.write('\t'.join((l,y,n,k))+'\n')
print(len(out),file=log)
