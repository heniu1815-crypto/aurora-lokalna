# Polski embedding lokalny: fastText PL, 80 wymiarów, INT8

Źródło: **fastText Polish word vectors (Common Crawl + Wikipedia)**, Facebook AI
Research (FAIR, obecnie Meta AI). Oryginał: https://fasttext.cc/docs/en/crawl-vectors.html
i https://dl.fbaipublicfiles.com/fasttext/vectors-crawl/cc.pl.300.vec.gz .
Autorzy publikacji: Edouard Grave, Piotr Bojanowski, Prakhar Gupta, Armand
Joulin, Tomas Mikolov, *Learning Word Vectors for 157 Languages* (LREC 2018),
https://aclanthology.org/L18-1550/ .

Dane w `polish-fasttext80.i8` zmodyfikowano dla Aurora Lokalna: wybrano
najczęstsze polskie formy z listy fastText i wybrane dodatkowe formy codziennych
słów; znormalizowano i wycentrowano oryginalne wektory 300D, zmniejszono wymiar
przez PCA z pominięciem pierwszego kierunku głównego i zapisano przy użyciu
kwantyzacji INT8. Aurora oblicza średnią z rozpoznanych słów i normalizuje ją,
bez internetowego API i bez klucza. Nazwy własne, nowe słowa, negacje i
złożone zdania należy traktować jako ograniczenia. Jest to embedding słów z
uśrednianiem, nie model transformerowy uczony na parach zdań.

Oryginalny model i pochodny plik `polish-fasttext80.i8` są na licencji
**Creative Commons Attribution–ShareAlike 3.0 Unported (CC BY-SA 3.0)**.
Pełna licencja: `LICENSE-CC-BY-SA-3.0.txt`,
https://creativecommons.org/licenses/by-sa/3.0/ . Dotyczy danych modelu,
nie kodu Aurora Lokalna.

## Odtworzenie danych

Wystarczy Python 3.12+ i NumPy 2.3.5. Pobierz pierwsze 128 MiB źródłowego
gzip (to wystarcza do odtworzenia słownika łącznie z uzupełnieniami):

```sh
curl -fL -r 0-134217727 https://dl.fbaipublicfiles.com/fasttext/vectors-crawl/cc.pl.300.vec.gz -o cc.pl.prefix.gz
OPENBLAS_NUM_THREADS=5 python build_polish_fasttext.py cc.pl.prefix.gz polish-fasttext80.i8
```

SHA-256 pobranego fragmentu: `da7635d0051487808b9a84f69c286f0e9cdcef04c6d0869b3473b1b8e2c76771`.
W archiwum pobierania fragmentu brakuje końcówki gzip; skrypt przewiduje ten stan.
Kolejność słów pochodzi z pliku źródłowego. Wektor zbudowany z inną biblioteką BLAS
może różnić się o jednostkę kwantyzacji na niektórych współrzędnych.
