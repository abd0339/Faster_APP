# Old migrations

These files were run by hand on the server and are kept as history. They are all
part of the first Flyway version. Do not add files here.

A change to the tables now goes in `backend/src/main/resources/db/migration`, as
`V2__short_name.sql`, `V3__short_name.sql` and so on. The backend runs new files by
itself when it starts. Never change a file that already ran.
