#ifndef GIFSICLE_CONFIG_H
#define GIFSICLE_CONFIG_H

#define HAVE_INTTYPES_H 1
#define HAVE_STDINT_H 1
#define HAVE_STDLIB_H 1
#define HAVE_STRING_H 1
#define HAVE_STRINGS_H 1
#define HAVE_MEMORY_H 1
#define HAVE_UNISTD_H 1
#define HAVE_SYS_STAT_H 1
#define HAVE_SYS_TYPES_H 1
#define HAVE_SYS_SELECT_H 1

#define HAVE_INT64_T 1
#define HAVE_UINT64_T 1
#define HAVE_UINTPTR_T 1

#define HAVE_MKSTEMP 1
#define HAVE_POW 1
#define HAVE_STRERROR 1
#define HAVE_STRTOUL 1

#define HAVE___SYNC_ADD_AND_FETCH 1
#define ENABLE_THREADS 1

#define SIZEOF_FLOAT 4
#define SIZEOF_UNSIGNED_INT 4
#ifdef __LP64__
# define SIZEOF_UNSIGNED_LONG 8
# define SIZEOF_VOID_P 8
#else
# define SIZEOF_UNSIGNED_LONG 4
# define SIZEOF_VOID_P 4
#endif

#define STDC_HEADERS 1
#define X_DISPLAY_MISSING 1
#define PATHNAME_SEPARATOR '/'
#define RANDOM random

#define PACKAGE "gifsicle"
#define PACKAGE_NAME "gifsicle"
#define PACKAGE_TARNAME "gifsicle"
#define PACKAGE_VERSION "1.91-lossy"
#define PACKAGE_STRING "gifsicle 1.91-lossy"
#define PACKAGE_BUGREPORT ""
#define PACKAGE_URL ""
#define VERSION "1.91-lossy (Android)"

#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Use the clean-failing malloc library in fmalloc.c. */
#define GIF_ALLOCATOR_DEFINED 1
#define Gif_Free free

#ifdef __cplusplus
}
#endif

#endif /* GIFSICLE_CONFIG_H */
