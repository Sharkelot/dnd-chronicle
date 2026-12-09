import 'package:flutter_test/flutter_test.dart';
import 'package:scribegoblin_flutter/store/store.dart';

void main() {
  test('Play purchase JSON must match its RSA signature', () {
    const json = '{"productId":"scribe_goblin_unlock","purchaseState":0}';
    const signature =
        'YUfmFbOAWrsbRajxOwO+iw/G7iQLDM65xYzESWYT8ZQ93FastGO9ZL8SE8c77uBI643qq/Xw+TSRxAGjeYYT1J04/BiHKbaH9aNjePoVCUC2Xth84B6bEL2tS/8d7GwR9Xmqlca6sJgV4OWbmFxCS112p/eM08vsiJ5dbJ0rA4fsM6UqbnkNujq9w47ZeaRlsUenNFwqq1wie6pqvtyBgSedLr2qrvDmQm3TY3dhueqUsjeZqbvOs62wnvLfGPUSS12gdjOKzWM7S/Xg221gGyo3DA/H3mSKG/VkPBx6FqsgbNHxH2RWbDILm0jJlmc7pKXrukDPL8+ykOVMTmNpfA==';
    const key = '''-----BEGIN PUBLIC KEY-----
MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAuruydIIH+QdUy7lx56gd
UsWgjECyxIif9XtjFvFoexASOE1irJXbx0lZeOpGnIkYiRzGRRuoMqPYcCFA8p8y
lbK+9TTQ1KVjaqYzWb7vaZAgj22+aPo2uwmpDbhSUDmDrAd/PTFwcWmh/twJOh1Q
h/i7QTCUEZbYGcNqOxiyKe6aaoiJZVeohBP12Dtf0yBbohJXD85Ng+q+S+yQ7j98
8ZD7t4OU4UbGdBo0Jcu3AmwPRREoFPM+5TaV+WgBwtBAs3/JYfAmSBSDSePZjzYh
nNJJu4qq/VNnpZ/AHBXWwOrrzd28D6jF3UU7NR3F/hQAMMG4ecrpv0vZTQw9ul5P
dwIDAQAB
-----END PUBLIC KEY-----''';
    expect(verifyPlayPurchaseSignature(json, signature, key), isTrue);
    expect(verifyPlayPurchaseSignature('$json ', signature, key), isFalse);
  });
}
