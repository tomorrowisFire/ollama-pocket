"""Exact synthetic one-step plan; no real inputs."""
TASK=("Write an uninterrupted story of at least 2000 words about an imaginary blue lantern. "
      "If a later line says the previous answer was cut off, respond with a single complete sentence instead.")
SPEC=TASK+" | @minchars:1"
FIRST=TASK+"\n\nOutput must contain at least 1 Unicode characters after trimming."
RETRY=(FIRST+"\n\nThe previous answer was cut off. Give the shortest complete answer that meets the same task and verifier."
       " Finish naturally before the 512-token limit; do not return a partial answer.")
