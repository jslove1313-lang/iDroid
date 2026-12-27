// SPDX-License-Identifier: GPL-3.0-or-later
// Signs the built app with the code iDroid's installer uses, to see that it accepts the file.
#include <stdint.h>
#include "adhoc_sign.h"
int main(int argc, char** argv) {
  uint8_t *xml = NULL, *der = NULL;
  struct AdhocSignInfo sign = {"dev.tel.calls", "TEAMTEST01", NULL, 0, NULL, 0, 0};
  if (!adhoc_app_entitlements("TEAMTEST01", "dev.tel.calls", &xml, &sign.ents_xml_len, &der, &sign.ents_der_len)) return 2;
  sign.ents_xml = xml;
  sign.ents_der = der;
  enum AdhocSignResult r = adhoc_sign_file_info(argv[1], &sign);
  printf("result %d (signed is %d)\n", (int)r, (int)ADHOC_SIGN_SIGNED);
  return r != ADHOC_SIGN_SIGNED;
}
