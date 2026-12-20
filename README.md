## Сборка

```sh
./gradlew build installDist
```

## Запуск

```sh
./lama examples/Sort.lama
```

## Sort, 10 000 чисел

| Вариант | Время, с |
|---|---:|
| Truffle, ARM64 | 11,669 |
| lamac, x86-64 под Rosetta | 39,440 |
| `lamac -s`, внутренний интерпретатор | 143,012 |
| `lamac -i`, рекурсивный интерпретатор | 491,564 |

Graal скомпилировал `inner` и `rec` сначала на уровне Tier 1, затем на Tier 2.

```console
$ ./lama --trace-compilation examples/Sort.lama
[engine] opt done   inner   |Tier 1|
[engine] opt done   inner   |Tier 2|
[engine] opt done   rec     |Tier 1|
[engine] opt done   rec     |Tier 2|
```

```sh
python3 bench/benchmark.py --native ./Sort
lamac -s examples/Sort.lama
lamac -i examples/Sort.lama
```

Реализованы только штук 5 основных встроенных функций Lama (read, write, length, string, stringcat), остальные для тестов не нужны(понятно что при желании можно и все поддержать)