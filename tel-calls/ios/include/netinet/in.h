#pragma once
#include <stdint.h>
struct in_addr { uint32_t s_addr; };
struct sockaddr_in { uint8_t sin_len, sin_family; uint16_t sin_port; struct in_addr sin_addr; char sin_zero[8]; };
_Static_assert(sizeof(struct sockaddr_in) == 16, "Darwin's sockaddr_in");
#define INADDR_LOOPBACK 0x7f000001u
