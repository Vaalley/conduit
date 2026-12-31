# Frozen wording for tests

Unit tests and gametests expect the sentences in these files, not the ones players see. That way
`src/main/resources/mctraveler/{messages,help}.txt` can be reworded without breaking a test.

- A new message needs no entry here: tests fall back to the real file.
- When a change in the code alters what a message has to say or which `{placeholders}` it has,
  update its line here too.
- When a message is removed, remove it here too.

`MessagesFileTest` checks the real files for mistakes that would reach players.
