GovCare Universal Clinical PDF Test Pack - 10 patient-neutral synthetic PDFs

SOFTWARE TESTING ONLY. All measurements and laboratory branding are invented.
These files contain no patient name, patient number, NIC or date of birth.
They can be previewed with any authorized selected patient without a printed-identity mismatch.
Use synthetic test patients when testing saves or assessments; these are not actual patient results.
The original fixed-identity pack is unchanged. Use the PDFs in THIS new pack.

HOW TO USE
1. Select an authorized patient in GovCare, then browse or drop these PDFs into Upload clinical reports.
2. Added files are read automatically. Preview extracted values; reading alone does not apply or save them.
3. With no printed identity, identity status is UNVERIFIED. Explicitly confirm the selected source and
   approve values before applying them. Patient authorization and genuine mismatch protections remain active.
4. Age comes from the selected EHR patient. Manually verify all required history fields and review units.
5. Explicit saving, duplicate detection and corrected versions should be tested on synthetic patients only.
   Previewing identical files alone does not make them already-saved duplicates.

FILES AND EXPECTED RESULTS
01: Twelve supported numeric fields; four history answers for manual verification.
02: Five renal measurements; unprinted inputs stay missing.
03: Eight measurements in alternative units; check normalized values and preserved originals.
04: Five competing results at the same collection time as 01; choose the source explicitly.
05: Unsupported parameters only; NO_SUPPORTED_MEASUREMENTS and no form changes are expected.
06: Image-only scan with no embedded text; OCR_REQUIRED is expected without configured OCR.
07: Identity-free source with three renal values; explicit identity confirmation is still required.
08: One valid percentage plus four rejected values; PARTIAL status and manual review are expected.
09: Exact byte-for-byte duplicate of 01. Duplicate reuse is scoped to the selected patient and saved content.
10: Corrected version of 01 with two changed renal values; preserve prior source history when saving a revision.

READING IS NOT CLINICAL VERIFICATION
An OCR-required, unsupported or rejected-value case is an intentional negative test, not a broken upload.
None of these PDFs guarantees a complete assessment: missing inputs remain editable and required.
Report dates are synthetic. Only explicit collection timestamps may be used as specimen dates.
expected_results.json lists normalized values, statuses, identity expectations and SHA-256 fingerprints.
SHA256SUMS.txt verifies the files. Case 09 equals 01; case 10 has a different fingerprint.
