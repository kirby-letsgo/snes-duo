#pragma once
#include <stdio.h>

/* Each test executable defines: int sd_test_failures = 0; */
extern int sd_test_failures;

#define CHECK(cond)                                                                                \
  do {                                                                                             \
    if (!(cond)) {                                                                                 \
      fprintf(stderr, "%s:%d: CHECK failed: %s\n", __FILE__, __LINE__, #cond);                     \
      sd_test_failures++;                                                                          \
    }                                                                                              \
  } while (0)

#define TEST_EXIT(name)                                                                            \
  do {                                                                                             \
    if (sd_test_failures) {                                                                        \
      fprintf(stderr, "%s: %d failure(s)\n", name, sd_test_failures);                              \
      return 1;                                                                                    \
    }                                                                                              \
    printf("%s: all passed\n", name);                                                              \
    return 0;                                                                                      \
  } while (0)
