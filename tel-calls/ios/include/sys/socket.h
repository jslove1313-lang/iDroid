#pragma once
#include <stddef.h>
typedef long ssize_t;
struct sockaddr;
#define AF_INET 2
#define SOCK_STREAM 1
#define SOL_SOCKET 0xffff
#define SO_NOSIGPIPE 0x1022
int socket(int, int, int);
int connect(int, const struct sockaddr*, unsigned int);
int setsockopt(int, int, int, const void*, unsigned int);
ssize_t send(int, const void*, size_t, int);
ssize_t recv(int, void*, size_t, int);
