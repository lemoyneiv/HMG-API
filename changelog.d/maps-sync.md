- **The hook maps are on storage before they replace the old ones.** The install checks each
  copied map file's md5, but that check reads the copy back from memory, so it passed before the
  file was written out; a head unit that lost power soon after could keep a map file of all
  zeros, and every on-car mapping failed on it until a reinstall (#470). The install now syncs
  the new maps to storage before swapping them in, and again after. Tested off-car.
