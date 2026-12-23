# SPieGeL core

!!! note "Historical context"
    This is the original Dutch core note, retained for traceability. For the current English specification and decision log, see [Analysis](analysis/README.md), the [functional requirements](analysis/03-requirements/functional.md) and the [ADR index](adr/README.md). If this historical note and those documents differ, the current decision log prevails.

## Basis: Cool URIs

Ik maak een linked data service met Spring Boot. De basisspecificatie van een linked data service vind je in [Cool URIs for the Semantic Web](https://www.w3.org/TR/cooluris/).

We willen hiervan oplossingspatronen 4.1 en 4.2 ondersteunen:

- [4.1 Hash URIs](https://www.w3.org/TR/cooluris/#hashuri)
- [4.2 303 URIs forwarding to One Generic Document](https://www.w3.org/TR/cooluris/#r303gendocument)

4.3 303 URIs forwarding to Different Documents doen we niet.

Secties [4.6](https://www.w3.org/TR/cooluris/#linking) en [4.7](https://www.w3.org/TR/cooluris/#implementation) zijn ook relevant.

Het `/id/` patroon voor Resource identifiers en het overeenkomstige `/doc/` patroon voor een document/representatie van die resource volgen we niet noodzakelijk. Dit is wel de default maar moet configureerbaar zijn via uri templates in de (yaml) configuratie van de gedeployde applicatie. Het gaat vooral om het mechanisme.

## Configureerbaarheid

Een belangrijk aspect is dat de applicatie moet gedeployed kunnen worden in verschillende contexten en setups (via configuraties):

- **Data:** het patroon van een Resource id, de uri van een resource (het `/id/` patroon in de cooluri spec) is niet fixed. Datasets kunnen resources beschrijven met andere uri patronen (de Resource id). De resources in een dataset hebben niet noodzakelijk hetzelfde resource id patroon.
- **Representatie/document logica:** de vertaling van een Resource id, de unieke uri van een resource, naar de url van een beschrijving/document van die resource (bv. het `/doc/` patroon) is ook niet fixed. We willen wel dat dit bookmarkable url's zijn. Maar de url, het description endpoint, en de redirect rules van een resource id naar zijn beschrijving/document moeten configureerbaar zijn.
- **Deployment setup:** redirect en document endpoints kunnen afhankelijk zijn van deployment en tussenliggende architectuur. Er kan beslist worden om redirects door tussenliggende architectuur af te handelen (i.e. reverse proxies).
- **Het mechanisme** gespecificeerd in cool uri's is dus wel heel belangrijk. Maar de resource id en document url's moeten configureerbaar zijn.

Uiteraard kunnen er defaults zijn. Maar deze zijn overschrijfbaar via configuratie.

Redirect endpoints zijn optioneel. De echte core van de applicatie zijn de description/document endpoints.

## Soorten endpoints

De applicatie is echter niet enkel een linked data service zoals beschreven in de cooluri spec; dit moet wel de core functionaliteit zijn. Het voorziet ook andere soorten (optionele) endpoints en functionaliteiten die geënabled en geconfigureerd moeten kunnen worden:

- redirect endpoints
- description/document endpoints
- sparql query endpoints
- domain specific html endpoints (portal/landing page)
- endpoints to static content (i.e. json ld context files)
- collection/list endpoints
- ontology/vocabulary endpoints
- ...

Per soort/type endpoint kunnen er verschillende concrete endpoints geconfigureerd zijn via uri templates. De uri templates kunnen variabelen en regex patronen bevatten. Aan elk zo'n concreet geconfigureerd endpoint kan dan specifieke configuratie hangen (te bevragen datasource, resource uri resolver, allowed profiles en daarbijhorende queries en html view, bepaald gedrag,...).

Een inkomende http request moet gemapt kunnen worden op 1 van deze geconfigureerde endpoints. De configuratie bevat al wat nodig is voor verdere afhandeling van de gemapte request. De specifieke request mapping is dus geconfigureerd in de yaml configuratie (en niet via restcontroller annotaties, het is een soort van dynamische routing op basis van configuratie). De code die deze configuratie uiteindelijk interpreteert en afhandelt moet zoveel mogelijk geïntegreerd zijn met Spring Boot en Spring MVC.

Dit zijn de verschillende soorten endpoints. Ik geef de soorten endpoints maar een naam om ze te kunnen benoemen en er naar te kunnen verwijzen in dit document; deze naam komt niet noodzakelijk overeen met andere documentatie in dit project.

### 1. "Redirect" endpoints

Dit zijn de "resource id" endpoints die een redirect uitvoeren op basis van een geconfigureerde rule. Deze rules kunnen placeholders bevatten die ingevuld moeten worden met variabelen uit de gematchte uri template.

Redirect endpoints zijn optioneel en moeten afhankelijk van de gekozen setup geconfigureerd kunnen worden of niet (redirects kunnen immers ook geïmplementeerd worden door reverse proxies etc.).

### 2. "Document" endpoints

Dit zijn de endpoints die een representatie, een beschrijving, van een Resource teruggeven in een formaat bepaald op basis van content negotiatie. Dit is de core functionaliteit van de applicatie.

Deze endpoints worden ook via uri templates geconfigureerd. Heel generieke of juist heel specifieke. In de yaml config hangt aan elke uri template specifieke configuratie (direct of indirect) nodig voor de verdere afhandeling van de inkomende request die er op gemapt wordt (bijvoorbeeld: de te bevragen datasource, de gesupporteerde profiles met per profile de uit te voeren queries, html view en json ld context, ...). De uri templates kunnen ook variabelen bevatten die als placeholders gebruikt kunnen worden in de configuratie en/of als een map van variabelen gecapteerd kunnen worden die in de verdere afhandeling van de request gebruikt kunnen worden waar nodig (bijvoorbeeld om bepaalde placeholders in uit te voeren queries in te vullen).

Dit zijn ook de endpoints waar echte content negotiatie moet ondersteund worden om het gewenste formaat van de http response te bepalen (de beschrijving van een resource volgens een bepaald formaat en profile).

Dit is een document endpoint. Het is dus belangrijk dat de exacte Resource identifier bepaald kan worden op basis van de inkomende request, de gemapte uri template en zijn bijhorende config. De geconfigureerde datasource moet immers bevraagd worden om een beschrijving van deze Resource identifier te verkrijgen. De configuratie gebonden aan de uri template moet dit dus ondersteunen. Dit kan misschien ook weer afhankelijk zijn van setup deployment omgeving.

De description endpoints moeten ook direct bevraagbaar zijn door een http client (i.e. zonder redirect), je kan ze dus in een hyperlink capteren (bookmarkable).

### 3. "Sparql" endpoints

Dit zijn de endpoints die als sparql endpoint fungeren op een geconfigureerde datasource (zie [SPARQL 1.1 Protocol](https://www.w3.org/TR/sparql11-protocol/)). Deze endpoints worden ook via uri templates geconfigureerd met de specifieke datasource die bevraagd wordt. Hier gebeurt ook content negotiatie.

### 4. "Home/Portaal" endpoints

Specifieke html endpoints die naar een home of portaal pagina leiden.

### 5. Collection/List endpoints

### 6. Static content endpoints

I.e. json ld context.

### 7. "Spring Boot actuator" endpoints

### 8. "Andere" endpoints

Endpoints waar ik nu niet aan denk of die custom zijn.

## Deployment setups

De applicatie moet ook kunnen werken onder verschillende deployment setups (i.e. de infrastructuur waarachter de applicatie gedeployed is, bv. direct bereikbaar, reverse proxies, load balancers, kubernetes, ...). De applicatie moet dus afhankelijk van de setup anders geconfigureerd kunnen worden indien dit nodig is.

### Single tenant

Het meest eenvoudige geval is dat we per tenant/domain een applicatie deployen. De base url van een resource id (uri) kan dan per gedeployde instantie geconfigureerd zijn.

### Multi-tenant

Indien we multi tenants (domeinen) willen ondersteunen door een gedeployde instantie moet de tenant (het domein) van een inkomende request bepaald kunnen worden. Dit kan:

- **host based:** de hostname (het domein) van de originele http client request moet bepaald kunnen worden;
- **path based:** waarbij de reverse proxy een forward doet naar een bepaald domein specifiek path.

Elke tenant heeft zijn eigen endpoint configuraties. Datasources kunnen mogelijks gedeeld zijn. 
