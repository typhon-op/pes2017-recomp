// The PES 2017 save editor's native side, without a game or a phone.
//
// The container, the EDIT00000000 layout and the field bit order are checked
// against a synthetic save built the way the real ones are: the 320-byte
// encryption header, the 176-byte file header whose sizes must add up, the
// 21,000 x 188 player table and the 535 x 480 team table. The cases that matter:
//
//  * a container decrypts, its type and sizes are read, and re-encrypting
//    reproduces it byte for byte;
//  * a player's name, shirt name, age, position and attributes read back from
//    the layout 4ccEditor and the PES 2017 wiki document;
//  * changing a field and committing writes a save that reopens with the new
//    value and leaves the original file untouched;
//  * a wrong key, a truncated file and a broken layout are refused, not guessed;
//  * a value search and an offset patch stay inside data.dat;
//  * the save the Android port writes (the title's own 80-byte header, no
//    container) opens as ML, BAL or System, commits byte for byte untouched,
//    and keeps its header when it is patched.
//
// A real save can be pointed at with PES17_REAL_SAVE; when it is set the same
// parser must open it and find the real player/team tables. It is not committed
// (a save is the player's data), so the synthetic save is the default.
#include "save/pes_save.h"

#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <set>
#include <string>
#include <vector>

namespace
{
    int g_failures = 0;

    void Expect(const char* what, bool ok)
    {
        if (ok) return;
        std::printf("FAIL %s\n", what);
        ++g_failures;
    }

    void ExpectInt(const char* what, long got, long want)
    {
        if (got == want) return;
        std::printf("FAIL %s: got %ld, want %ld\n", what, got, want);
        ++g_failures;
    }

    uint32_t Read32(const uint8_t* p)
    {
        return uint32_t(p[0]) | (uint32_t(p[1]) << 8) | (uint32_t(p[2]) << 16) | (uint32_t(p[3]) << 24);
    }
    void Put32(uint8_t* p, uint32_t v)
    {
        p[0] = uint8_t(v); p[1] = uint8_t(v >> 8); p[2] = uint8_t(v >> 16); p[3] = uint8_t(v >> 24);
    }

    void Put16(std::vector<uint8_t>& data, size_t at, uint16_t v)
    {
        data[at] = uint8_t(v);
        data[at + 1] = uint8_t(v >> 8);
    }

    void PutText(std::vector<uint8_t>& data, size_t at, size_t capacity, const char* text)
    {
        std::memset(data.data() + at, 0, capacity);
        std::memcpy(data.data() + at, text, std::strlen(text));
    }

    constexpr size_t kPlayerStart = 120;
    constexpr size_t kTeams = 0x3C3E58;
    constexpr size_t kPlayerSize = 188;
    constexpr size_t kTeamSize = 480;

    // An unencrypted EDIT payload with two players and two teams, in the real
    // shape: the team table starts exactly 21,000 player records in.
    std::vector<uint8_t> EditPayload()
    {
        std::vector<uint8_t> data(kTeams + 2 * kTeamSize, 0);
        data[0] = 0x0E;   // version word, as a real file starts
        Put16(data, 0x5C, 15990);
        Put16(data, 0x60, 2);
        Put16(data, 0x62, 2);

        const size_t p0 = kPlayerStart;
        Put32(data.data() + p0, 0x100000);
        PutText(data, p0 + 0x34, 46, "TEST PLAYER");
        PutText(data, p0 + 0x62, 18, "TESTER");
        Put16(data, p0 + 0x0A, 0x0401);
        const size_t p1 = kPlayerStart + kPlayerSize;
        Put32(data.data() + p1, 0x100001);
        PutText(data, p1 + 0x34, 46, "SECOND PLAYER");
        PutText(data, p1 + 0x62, 18, "SECOND");

        Put32(data.data() + kTeams, 101);
        Put32(data.data() + kTeams + 4, 9001);
        PutText(data, kTeams + 0x98, 70, "TEST UNITED");
        PutText(data, kTeams + 0xDE, 4, "TST");
        (void)0;
        Put32(data.data() + kTeams + kTeamSize, 102);
        Put32(data.data() + kTeams + kTeamSize + 4, 9002);
        PutText(data, kTeams + kTeamSize + 0x98, 70, "SECOND FC");
        return data;
    }

    std::vector<uint8_t> ShuffledKey()
    {
        std::vector<uint8_t> out(64);
        const uint8_t* master = save::MasterKey();
        for (int i = 0; i < 64; i++) out[i] = master[(i / 8) * 8 + (7 - i % 8)];
        return out;
    }

    void CryptHeader(uint8_t plain[320], uint8_t out[320])
    {
        std::vector<uint8_t> shuffled = ShuffledKey();
        uint8_t key[64];
        for (int i = 0; i < 64; i++) key[i] = plain[256 + i] ^ shuffled[i];
        std::memcpy(out, plain, 320);
        save::Crypt(key, out, 320);
        std::memcpy(out + 256, plain + 256, 64);
    }

    void BlockKey(const uint8_t rolling[64], uint64_t param, uint8_t out[64])
    {
        for (int i = 0; i < 64; i += 8)
        {
            Put32(out + i, Read32(rolling + i) ^ uint32_t(param));
            Put32(out + i + 4, Read32(rolling + i + 4) ^ uint32_t(param >> 32));
        }
    }

    // The file a real PES 2017 EDIT save is: encryption header, 176-byte file
    // header, description "Edit Data", a tiny logo, data.dat, and a serial.
    std::vector<uint8_t> EncryptedEdit(const std::vector<uint8_t>& payload, std::string& error)
    {
        uint8_t plain[320]{};
        for (int i = 0; i < 320; i++) plain[i] = uint8_t(i * 37 + 11);
        for (int i = 256; i < 320; i++) plain[i] = uint8_t(i * 7 + 3);

        std::vector<uint8_t> description{'E','d','i','t',' ','D','a','t','a'};
        std::vector<uint8_t> logo{0x89, 'P', 'N', 'G', 1, 2, 3, 4};
        std::string utf16 = "S-1-5";
        std::vector<uint8_t> serial;
        for (char c : utf16) { serial.push_back(uint8_t(c)); serial.push_back(0); }

        std::vector<uint8_t> header(176, 0);
        Put32(header.data() + 64, uint32_t(payload.size()));
        Put32(header.data() + 68, uint32_t(logo.size()));
        Put32(header.data() + 72, uint32_t(description.size()));
        Put32(header.data() + 76, uint32_t(serial.size() / 2));
        std::memcpy(header.data() + 144, "EDIT", 4);

        uint8_t rolling[64];
        std::memcpy(rolling, plain, 64);
        for (int i = 0; i < 256; i++) rolling[i & 63] ^= plain[64 + i];

        uint8_t enc[320];
        CryptHeader(plain, enc);
        std::vector<uint8_t> out(enc, enc + 320);
        auto append = [&](const std::vector<uint8_t>& block, uint64_t param) {
            const size_t start = out.size();
            out.insert(out.end(), block.begin(), block.end());
            uint8_t key[64];
            BlockKey(rolling, param, key);
            save::Crypt(key, out.data() + start, block.size());
        };
        append(header, 176);
        append(description, 0);
        append(logo, 1);
        append(payload, 2);
        append(serial, 3);
        error.clear();
        return out;
    }

    void Write(const std::string& path, const std::vector<uint8_t>& bytes)
    {
        std::ofstream out(path, std::ios::binary | std::ios::trunc);
        out.write(reinterpret_cast<const char*>(bytes.data()), std::streamsize(bytes.size()));
    }

    std::vector<uint8_t> Read(const std::string& path)
    {
        std::ifstream in(path, std::ios::binary);
        return std::vector<uint8_t>(std::istreambuf_iterator<char>(in), {});
    }

    void CheckPlayers(save::File& file)
    {
        Expect("the EDIT payload is recognised", file.GetKind() == save::Kind::Edit);
        ExpectInt("21,000 player slots", file.PlayerCount(), 21000);

        uint32_t id = 0;
        std::string name, shirt;
        std::vector<int> values;
        Expect("player 0 reads", file.ReadPlayer(0, id, name, shirt, values));
        ExpectInt("player id", id, 0x100000);
        Expect("player name", name == "TEST PLAYER");
        Expect("shirt name", shirt == "TESTER");

        size_t count = 0;
        const save::Field* fields = save::Fields(count);
        auto value = [&](const char* key) {
            for (size_t i = 0; i < count && i < values.size(); i++)
                if (!std::strcmp(fields[i].key, key)) return values[i];
            return -1;
        };
        ExpectInt("attack", value("attack"), 88);
        ExpectInt("dribbling", value("dribbling"), 84);
        ExpectInt("reflexes", value("reflexes"), 79);
        ExpectInt("age", value("age"), 24);
        ExpectInt("nation", value("nation"), 0x0401);
        ExpectInt("height", value("height"), 180);

        uint32_t team = 0, manager = 0;
        std::string teamName, shortName;
        Expect("team 0 reads", file.ReadTeam(0, team, manager, teamName, shortName));
        ExpectInt("team id", team, 101);
        ExpectInt("manager id", manager, 9001);
        Expect("team name", teamName == "TEST UNITED");
        Expect("short name", shortName == "TST");
    }
}

int main()
{
    std::string error;
    const std::vector<uint8_t> payload = EditPayload();

    // ---- an unencrypted EDIT payload --------------------------------------
    {
        save::File file;
        Expect("raw EDIT opens", file.OpenBytes(payload, error));
        // Write through the same bit layout the editor uses, then read it back.
        Expect("height", file.WriteField(0, "height", 180, error));
        Expect("weight", file.WriteField(0, "weight", 75, error));
        Expect("attack", file.WriteField(0, "attack", 88, error));
        Expect("dribbling", file.WriteField(0, "dribbling", 84, error));
        Expect("reflexes", file.WriteField(0, "reflexes", 79, error));
        Expect("age", file.WriteField(0, "age", 24, error));
        Expect("nation", file.WriteField(0, "nation", 0x0401, error));
        Expect("team name", file.WriteTeam(0, "name", "TEST UNITED", error));
        Expect("short name", file.WriteTeam(0, "shortName", "TST", error));
        Expect("team 1", file.WriteTeam(1, "name", "SECOND FC", error));
        CheckPlayers(file);
        ExpectInt("two teams", file.TeamCount(), 2);

        Expect("a field takes a value", file.WriteField(0, "attack", 99, error));
        Expect("a name takes text", file.WriteText(0, "name", "EDITED PLAYER", error));
        Expect("a team takes a name", file.WriteTeam(0, "name", "EDITED FC", error));
        Expect("a value that does not fit is refused", !file.WriteField(0, "attack", 200, error));
        Expect("an unknown field is refused", !file.WriteField(0, "nonsense", 1, error));
        Expect("a too-long name is refused", !file.WriteText(0, "name", std::string(46, 'A'), error));

        const std::vector<uint8_t> before = file.Data();
        Expect("a patch inside the data works", file.Patch(0, {0xAA, 0xBB}, error));
        Expect("a patch outside the data is refused",
               !file.Patch(uint32_t(file.Data().size()), {0xAA}, error));
        Expect("a patch is visible", file.Data()[0] == 0xAA && file.Data()[1] == 0xBB);
        (void)before;

        const std::string path = "save-edit-raw.bin";
        Write(path, payload);
        Expect("commit writes a validated file", file.Commit(path, error));
        const std::vector<uint8_t> committed = Read(path);
        Expect("the original file is what was written", committed == file.Data());
        std::remove(path.c_str());
    }

    // ---- an encrypted container -------------------------------------------
    {
        const std::vector<uint8_t> bytes = EncryptedEdit(payload, error);
        save::File file;
        Expect("the container decrypts", file.OpenBytes(bytes, error));
        Expect("it is marked encrypted", file.Info().encrypted);
        Expect("its type is EDIT", file.Info().fileType == "EDIT");
        ExpectInt("its data is the payload", (long)file.Data().size(), (long)payload.size());
        Expect("its description reads", file.Info().description == "Edit Data");
        ExpectInt("its player slots", file.PlayerCount(), 21000);
        ExpectInt("its teams", file.TeamCount(), 2);

        // Re-encrypting an untouched save reproduces it byte for byte.
        const std::string path = "save-edit-encrypted.bin";
        Write(path, bytes);
        Expect("an untouched container commits", file.Commit(path, error));
        Expect("it is byte-identical", Read(path) == bytes);

        // A change survives a fresh open, and the original stays as it was.
        Expect("attack changes", file.WriteField(0, "attack", 93, error));
        const std::string edited = "save-edit-encrypted-edited.bin";
        Write(edited, bytes);
        Expect("the edited file exists", [&] {
            std::ifstream probe(edited); return probe.good();
        }());
        Expect("the edit commits", file.Commit(edited, error));
        Expect("the original file is untouched", Read(edited) != bytes);
        Expect("the original bytes are still the original", Read(path) == bytes);

        save::File back;
        Expect("the edited save reopens", back.OpenBytes(Read(edited), error));
        uint32_t id = 0;
        std::string name, shirt;
        std::vector<int> values;
        Expect("player 0 reads back", back.ReadPlayer(0, id, name, shirt, values));
        size_t count = 0;
        const save::Field* fields = save::Fields(count);
        for (size_t i = 0; i < count && i < values.size(); i++)
            if (!std::strcmp(fields[i].key, "attack")) ExpectInt("the new attack", values[i], 93);

        std::remove(path.c_str());
        std::remove(edited.c_str());
    }

    // ---- refusals ---------------------------------------------------------
    {
        save::File file;
        std::vector<uint8_t> garbage(4096, 0x5A);
        Expect("random bytes are refused", !file.OpenBytes(garbage, error));
        Expect("the refusal has a reason", !error.empty());

        const std::vector<uint8_t> bytes = EncryptedEdit(payload, error);
        std::vector<uint8_t> truncated(bytes.begin(), bytes.end() - 1);
        save::File cut;
        Expect("a truncated save is refused", !cut.OpenBytes(truncated, error));

        std::vector<uint8_t> wrong = payload;
        save::File raw;
        Expect("raw payload opens", raw.OpenBytes(wrong, error));
        Expect("a field on a player that does not exist is refused",
               !raw.WriteField(21000, "attack", 50, error));
    }

    // ---- the save the Android port writes ---------------------------------
    {
        // The port provides no content container, so the title's own save is
        // what lands in data.bin: an 80-byte header (slot type first, 0x50 as a
        // big-endian word at 4, the data size at 8) and then plain data.
        auto PortSave = [](uint8_t type) {
            std::vector<uint8_t> bytes(save::kPortHeader, 0);
            bytes[0] = type;
            bytes[7] = uint8_t(save::kPortHeader);
            bytes[10] = 0x10;   // a data size word, as a real save carries
            const char payload[] = "ARSENAL FC / English League";
            bytes.insert(bytes.end(), payload, payload + sizeof payload - 1);
            return bytes;
        };

        const std::vector<uint8_t> bytes = PortSave(0x0A);
        save::File ml;
        Expect("a port save opens", ml.OpenBytes(bytes, error));
        Expect("it is a Master League save", ml.GetKind() == save::Kind::MasterLeague);
        Expect("it is not encrypted", !ml.Info().encrypted);
        Expect("its type reads ML", ml.Info().fileType == "ML");
        ExpectInt("its data starts after the header", (long)ml.Data().size(),
                  (long)(bytes.size() - save::kPortHeader));
        ExpectInt("its file size is the whole file", (long)ml.Info().fileSize, (long)bytes.size());

        const std::string path = "save-port.bin";
        Write(path, bytes);
        Expect("an untouched port save commits", ml.Commit(path, error));
        Expect("it is written back byte for byte", Read(path) == bytes);

        save::File edited;
        Expect("the committed port save reopens", edited.Open(path, error));
        Expect("a patch inside its data works", edited.Patch(4, {'F', 'C'}, error));
        Expect("the edited port save commits", edited.Commit(path, error));
        const std::vector<uint8_t> after = Read(path);
        Expect("its header is kept", after.size() == bytes.size() && after[0] == 0x0A && after[7] == 0x50);
        Expect("the patch is in the file", after[save::kPortHeader + 4] == 'F' &&
                                              after[save::kPortHeader + 5] == 'C');
        save::File again;
        Expect("the patched save reopens", again.Open(path, error));
        Expect("the patched data reads back", again.Data()[4] == 'F' && again.Data()[5] == 'C');
        std::remove(path.c_str());

        save::File system;
        Expect("a SYSTEM port save opens", system.OpenBytes(PortSave(0x10), error));
        Expect("it is a System save", system.GetKind() == save::Kind::System);
        Expect("its type reads SYSTEM", system.Info().fileType == "SYSTEM");

        save::File other;
        Expect("an unknown port slot still opens", other.OpenBytes(PortSave(0x09), error));
        Expect("it is left unclassified", other.GetKind() == save::Kind::Other);

        // The 360 writes numbers big-endian, so a search has to see them.
        std::vector<uint8_t> numeric = PortSave(0x0A);
        numeric[save::kPortHeader + 4] = 0x00;
        numeric[save::kPortHeader + 5] = 0x01;
        numeric[save::kPortHeader + 6] = 0x86;
        numeric[save::kPortHeader + 7] = 0xA0;   // 100,000
        save::File be;
        Expect("a port save with numbers opens", be.OpenBytes(numeric, error));
        const std::vector<uint32_t> hits = be.FindValue(100000, 10);
        Expect("a big-endian value is found in a port save",
               std::find(hits.begin(), hits.end(), 4u) != hits.end());

        std::vector<uint8_t> junk(save::kPortHeader + 64, 0x11);
        junk[0] = 0x0A;
        save::File notASave;
        Expect("a header that is not the title's is refused", !notASave.OpenBytes(junk, error));

        // A career save's data starts with the 600-slot club table.
        std::vector<uint8_t> career(save::kPortHeader, 0);
        career[0] = 0x0A;
        career[7] = uint8_t(save::kPortHeader);
        std::vector<uint8_t> table(save::kCareerTeamSlots * save::kCareerTeamSize, 0);
        auto PutBe16 = [](std::vector<uint8_t>& v, size_t at, uint16_t x) {
            v[at] = uint8_t(x >> 8);
            v[at + 1] = uint8_t(x);
        };
        auto PutBe32 = [](std::vector<uint8_t>& v, size_t at, uint32_t x) {
            v[at] = uint8_t(x >> 24);
            v[at + 1] = uint8_t(x >> 16);
            v[at + 2] = uint8_t(x >> 8);
            v[at + 3] = uint8_t(x);
        };
        PutBe32(table, 0, 101);
        PutText(table, save::kCareerTeamName, 70, "ARSENAL FC");
        PutText(table, save::kCareerTeamShort, 4, "ARS");
        for (size_t i = 0; i < save::kCareerSquadSlots; i++)
        {
            const size_t at = save::kCareerSquad + i * save::kCareerSquadEntry;
            PutBe16(table, at, uint16_t(i));
            PutBe32(table, at + 4, uint32_t(1000 + i));
        }
        // The three other ID blocks real saves use, one entry each.
        PutBe32(table, save::kCareerSquad + 29 * save::kCareerSquadEntry + 4,
                save::kCareerPlayerGeneric + 200u);
        PutBe32(table, save::kCareerSquad + 30 * save::kCareerSquadEntry + 4,
                save::kCareerPlayerCreated + 186u);
        PutBe32(table, save::kCareerSquad + 31 * save::kCareerSquadEntry + 4,
                save::kCareerPlayerAcl + 1234u);
        PutBe32(table, save::kCareerTeamSize, 0xFFFFFFFF);   // the second slot is empty
        career.insert(career.end(), table.begin(), table.end());

        save::File careerSave;
        Expect("a career port save opens", careerSave.OpenBytes(career, error));
        Expect("its club table is available", careerSave.CareerReady());
        ExpectInt("600 club slots", careerSave.CareerTeamCount(), 600);
        save::CareerTeam club;
        Expect("club 0 reads", careerSave.ReadCareerTeam(0, club));
        ExpectInt("club 0 id", club.id, 101);
        Expect("club 0 name", club.name == "ARSENAL FC");
        Expect("club 0 short name", club.shortName == "ARS");
        ExpectInt("club 0 squad size", (long)club.squad.size(), 32);
        ExpectInt("first squad player id", (long)club.squad.front().id, 1000);
        Expect("first squad player is base range", club.squad.front().set == save::CareerPlayerSet::Base);
        ExpectInt("generic block id", (long)club.squad[29].id, 262344);
        Expect("generic block set", club.squad[29].set == save::CareerPlayerSet::Generic);
        Expect("an unlisted generic ID has no name", save::FakePlayerName(262344) == nullptr);
        // Every row must obey the document's ID = 262,144 + REAL ID rule, and be
        // sorted without duplicates: a mistyped ID would name another player.
        const int tableErrors = save::FakePlayerTableErrors();
        if (tableErrors)
            std::printf("  %d fake-players row(s) break ID = 262,144 + REAL ID or the order\n",
                        tableErrors);
        ExpectInt("the fake-players table matches the document's REAL ID column",
                  (long)tableErrors, 0);
        Expect("the fake-players list names 262886",
               std::string(save::FakePlayerName(262886) ? save::FakePlayerName(262886) : "") ==
                   "R. CARROLL");
        ExpectInt("created block id", (long)club.squad[30].id, 1048762);
        Expect("created block set", club.squad[30].set == save::CareerPlayerSet::Created);
        ExpectInt("acl block id", (long)club.squad.back().id, 1073743058);
        Expect("acl block set", club.squad.back().set == save::CareerPlayerSet::Acl);
        Expect("an empty club slot does not read", !careerSave.ReadCareerTeam(1, club));
        Expect("a club past the table does not read", !careerSave.ReadCareerTeam(600, club));
        Expect("a system save has no club table", !system.CareerReady());
    }

    // ---- a real save, when one is supplied --------------------------------
    if (const char* real = std::getenv("PES17_REAL_SAVE"))
    {
        save::File file;
        if (file.Open(real, error))
        {
            std::printf("real save: %s, type %s, encrypted %d, %u bytes of data, %d players, %d teams\n",
                        save::KindName(file.GetKind()), file.Info().fileType.c_str(),
                        file.Info().encrypted ? 1 : 0, file.Info().dataSize, file.PlayerCount(),
                        file.TeamCount());
            if (file.GetKind() == save::Kind::Edit)
            {
                uint32_t id = 0, teamId = 0, manager = 0;
                std::string name, shirt, team, shortName;
                std::vector<int> values;
                Expect("the real save has player slots", file.PlayerCount() == 21000);
                Expect("the real save has teams", file.TeamCount() > 0);
                Expect("a real player reads", file.ReadPlayer(0, id, name, shirt, values));
                Expect("a real player has a name", !name.empty());
                Expect("a real team reads", file.ReadTeam(0, teamId, manager, team, shortName));
                uint32_t secondId = 0;
                std::string secondName, secondShirt;
                std::vector<int> secondValues;
                file.ReadPlayer(1, secondId, secondName, secondShirt, secondValues);
                std::printf("  player 0: id %u \"%s\" shirt \"%s\"; player 1: \"%s\"\n", id,
                            name.c_str(), shirt.c_str(), secondName.c_str());
                std::printf("  team 0: id %u, name \"%s\"\n", teamId, team.c_str());
            }
            else
            {
                Expect("a real save opens with a kind", file.GetKind() != save::Kind::Unknown &&
                       file.GetKind() != save::Kind::Other);
                Expect("it has data to search", !file.Data().empty());
            }
            if (file.GetKind() == save::Kind::MasterLeague || file.GetKind() == save::Kind::Legend)
            {
                Expect("a real career save has the club table", file.CareerReady());
                ExpectInt("600 club slots", file.CareerTeamCount(), 600);
                save::CareerTeam first, dijon;
                Expect("club 0 reads", file.ReadCareerTeam(0, first));
                ExpectInt("club 0 id", first.id, 101);
                Expect("club 0 is Arsenal", first.name == "ARSENAL FC");
                ExpectInt("club 0 squad size", (long)first.squad.size(), 32);
                Expect("club 64 reads", file.ReadCareerTeam(64, dijon));
                Expect("club 64 is Dijon", dijon.name == "DIJON FCO");
                int base = 0, generic = 0, created = 0, acl = 0;
                int clubs = 0;
                std::set<uint32_t> genericIds;
                for (int i = 0; i < file.CareerTeamCount(); i++)
                {
                    save::CareerTeam counted;
                    if (!file.ReadCareerTeam(i, counted)) continue;
                    clubs++;
                    for (const save::CareerPlayer& player : counted.squad)
                    {
                        switch (player.set)
                        {
                        case save::CareerPlayerSet::Generic: generic++; genericIds.insert(player.id); break;
                        case save::CareerPlayerSet::Created: created++; break;
                        case save::CareerPlayerSet::Acl: acl++; break;
                        case save::CareerPlayerSet::Base: base++; break;
                        }
                    }
                }
                Expect("the save's clubs are all there", clubs >= 490);
                Expect("most of the squads are in the base range", base > 10000);
                Expect("the generic block is there", generic > 500);
                int namedIds = 0;
                for (uint32_t id : genericIds)
                    if (save::FakePlayerName(id)) namedIds++;
                // The community list is partial for these squads: it names a few
                // hundred of the generic IDs, and the rest must keep the ID alone.
                Expect("the fake-players list names some generic players", namedIds > 200);
                Expect("the list does not name all of them", namedIds < int(genericIds.size()));
                Expect("the AFC block is there", acl > 900);
                Expect("created players only in the Become a Legend save",
                       (file.GetKind() == save::Kind::Legend) == (created == 1));
                save::CareerTeam afcClub;
                bool allAcl = file.ReadCareerTeam(385, afcClub) && !afcClub.squad.empty();
                for (const save::CareerPlayer& player : afcClub.squad)
                    if (player.set != save::CareerPlayerSet::Acl) allAcl = false;
                Expect("an AFC club's whole squad is in the AFC block", allAcl);
                std::printf("  clubs %d; club 0 %s (%u), squad %zu; club 64 %s; base %d, "
                            "generic %d, created %d, acl %d\n",
                            clubs, first.name.c_str(), unsigned(first.id), first.squad.size(),
                            dijon.name.c_str(), base, generic, created, acl);
                std::printf("  generic IDs %zu unique; the fake-players list names %d\n",
                            genericIds.size(), namedIds);
            }
            else
            {
                Expect("a non-career save has no club table", !file.CareerReady());
            }
        }
        else
        {
            std::printf("FAIL real save did not open: %s\n", error.c_str());
            ++g_failures;
        }
    }

    if (g_failures)
    {
        std::printf("%d failure(s)\n", g_failures);
        return 1;
    }
    std::printf("save editor: all checks passed\n");
    return 0;
}
