CalendarSon { // : Object is implied
	classvar toSecsDict, dataDir, <bufQueueMax = 5;
	var <year, firstJan, <bufQueue, <samplePaths, <currentBuf, prevBuf, <daysCSV, <sunrisesCSV, <samplesCSV,
	sunBus, <daysBind, <samplesBind, <sunrisesBind, <pattern, <isFreed = false, clock;

	*initClass {
        toSecsDict = Dictionary.newFrom([minute: 60, hour: 60*60, day: 24*60*60, week:7*24*60*60, fortnight:14*24*60*60, year: 365*24*60*60]);
		dataDir = "/home/brian/Data/Stationary Hydrophone Data Collected in the Upper Colorado River, Colorado, 2021-24/";

    }

	*new { |year|
		^super.new.init(year);
	}


	*toSecs { |timeSpan| //One of the symbols \minute, \hour, \day, \week, \fortnight, \year
        ^toSecsDict[timeSpan];
	}

	init { |y|
		year = y;
		daysCSV = dataDir ++ "%_CATA_01_US_every_day.csv".format(year);
		sunrisesCSV = dataDir ++ "McCoy_sunrise_sunset_%.csv".format(year);
		samplesCSV = dataDir ++ "%_CATA_01_US.csv".format(year);
		samplePaths = this.getSamplePaths(dataDir ++ "%_CATA_01_US/%_CATA_01_US_FILE_LIST.csv".format(year,year));
		sunBus = Bus.audio(Server.default,1);
		#firstJan, daysBind = this.makeDaysBind(daysCSV, sunBus);
		samplesBind = this.makeSamplesBind(samplesCSV, firstJan);
		sunrisesBind = this.makeSunrisesBind(sunrisesCSV, firstJan, sunBus);
		pattern = Pfset(
			{
				"Pattern started at %\n".postf(thisThread.clock.beats);
			},
			Ppar([daysBind, samplesBind, sunrisesBind], repeats:10),
			{
				"Finished at %\n".postf(thisThread.clock.beats);
				sunBus.free;
		});
		this.initQueue;
	}

	initQueue {
		Routine.run {
			//bufQueue = LinkedList.with(samplePaths.first);//dummy  for first rest
			bufQueue = LinkedList.new;
			CalendarSon.bufQueueMax.do {
				bufQueue.add(Buffer.read(Server.default, samplePaths.popFirst));
			};
			Server.default.sync;
			this.setBufForEvent;
			postln("Buffers loaded");
		};
	}

	free {
		if (isFreed, {
			^this;
		},{
			bufQueue.do(_.free);
			sunBus.free;
			currentBuf.free;
			prevBuf.free;
			bufQueue = sunBus = currentBuf = prevBuf = nil;
			isFreed = true;
		});
	}

	play {
		clock = TempoClock(CalendarSon.toSecs(\day));
		pattern.play(clock);
	}

	readDatetimes { |filepath|
		var datetimes = CSVFileReader.read(filepath,
			skipEmptyLines:true, skipBlanks:true);
		var col_names = datetimes.removeAt(0); //column headings.
		col_names = col_names.collect({|item, idx|
			if (item == "seconds_to_next") {
				\dur;
			} {
				item.asSymbol;
			}
		});
		datetimes = datetimes.collect({|row, idx|
			[row[0].asInteger, row[1].asInteger, row[2].asInteger, row[3].asInteger,
				row[4].asInteger, row[5].asInteger, row[6].asInteger, row[7].asInteger,
				row[8].asInteger, row[9], row[10], row[11]]
		});
		^[col_names, datetimes];
	}

	readSunrises { |filepath|
		var sunrises = CSVFileReader.read(filepath,
			skipEmptyLines:true, skipBlanks:true);
		var col_names = sunrises.removeAt(0); //column headings.
		col_names = col_names.collect({|item, idx|
			if (item == "seconds_to_next") {
				\dur;
			} {
				item.asSymbol;
			}
		});
		sunrises = sunrises.collect({|row, idx|
			[row[0], row[1].asInteger, row[2].asInteger, row[3].asInteger, row[4].asInteger]
		});
		^[col_names, sunrises];
	}

	makeDaysBind { |filepath, sunBus|
		var keys, days, firstJan, daysSeq, daysBind;

		#keys, days = this.readDatetimes(filepath);
		keys.postln;
		firstJan = days[0][6].postln;//New Year's Day in raw seconds
		postln("Everydays size: " + days.size);
		daysSeq = Pseq(days);
		daysBind = Pmono(\daySon,
			//\instrument, \daySon,
			\in, sunBus,
			\timeScale, Pfunc({ thisThread.clock.beatDur }),
			\envGate, 1, //Pseq([1], inf),
			\amp, 0.1,
			keys, daysSeq
		);
		postln("daysBind made");
		^[firstJan, daysBind];
	}

	manageBufQueue { |event|
		//postln("manageBufQueue");
		while {(bufQueue.size < bufQueueMax) && (samplePaths.size > 0)} {
					// Load the NEXT file asynchronously so it's ready for the next beat
				this.bufQueue.add(Buffer.read(Server.default, this.samplePaths.popFirst));
		};
		//postln("samplesPaths.size:" + this.samplePaths.size + "bufQueue.size:" + this.bufQueue.size);
	}

	setBufForEvent { |event|
		postln("setBufForEvent");
		this.manageBufQueue(event);
		prevBuf.free;
		prevBuf = currentBuf;

		// Pop the CURRENT file (which was loaded on the previous step)
		currentBuf = this.bufQueue.popFirst;

		// Free the previous buffer safely after it finishes playing
/*		thisThread.clock.sched(event[\dur] + 15, {
			if (prevBuf != nil, { postln("Freeing buffer: " + prevBuf.path.basename)});
			prevBuf.free;
			// Optional: add a check or manage a 3-slot queue to avoid freeing early
		});*/
		^currentBuf; // Return the ready buffer to Pbind
	}



	makeSamplesBind { |filepath, firstJan|
		var keys, samples, samplesSeq, daysSeq, secsToFirstSample, restToFirstSample, samplesBind;
		#keys, samples = this.readDatetimes(filepath);
		keys.postln;

		postln("samples.size: " ++ samples.size);
		secsToFirstSample = samples[0][6] - firstJan; //samples[0][6] indexes the raw_seconds field of the first sample row
		restToFirstSample = [0,0,0,0,0,0,0, Rest(secsToFirstSample), 0, "None", "None", "None"]; // \dur key will map to the rest
		postf("Samples[0] size: %. restToFirstSample size: %\n", samples[0].size, restToFirstSample.size);
		restToFirstSample.postln;
		//samplesSeq = Pseq([restToFirstSample] ++ samples);
		samplesSeq = Pseq(samples);
		postln("samples[0]: " ++ samples[0]);

		^samplesBind = Pmono(
			\sampleSon,
			\timeScale, Pfunc({ thisThread.clock.beatDur }),
			\envGate, 1,
			\amp, 1,
			\sampleLength, 60, //Audio sample files are example 60 seconds long
			keys, samplesSeq,
			\buf, Pfunc({ postln("Pfunc currentBuf: " + currentBuf); currentBuf }),
			\finish, this.setBufForEvent(_)//,
			//\callback, this.setBufForEvent(_)//{this.manageBufQueue(_)}
		);
	}

	makeSunrisesBind {|filepath, firstJan, sunBus|
		var keys, sunrises, secsToFirstSunrise, restToFirstSunrise, sunrisesSeq, sunrisesBind;
		#keys, sunrises = this.readSunrises(filepath);
		sunrises.postln;
		keys.postln;
		secsToFirstSunrise = sunrises[0][1] - firstJan;
		restToFirstSunrise = ["None", 0, 0, 0, Rest(secsToFirstSunrise)]; // rest will map to the \dur key
		sunrisesSeq = Pseq([restToFirstSunrise] ++ sunrises);
		^sunrisesBind = Pmono(\sunSon,
			//\instrument, \sunSon,
			\addAction, \addToHead,
			\out, sunBus,
			\timeScale, Pfunc({ thisThread.clock.beatDur }),
			\envGate, 1,
			\amp, 0.6,
			keys, sunrisesSeq;
		);
	}

	getSamplePaths {|csvPath| //E.g "./2022_CATA_01_US/2022_CATA_01_US_FILE_LIST.csv"
		var samplePaths = CSVFileReader.read(csvPath, skipEmptyLines:true, skipBlanks:true);
		samplePaths.removeAt(0); //column heading.
		samplePaths = samplePaths.collect({|row|
			//postln("Row:" + row[11]);
			csvPath.dirname.withTrailingSlash ++ row[0]; //Filepaths of sample audio file are in only column of CSV file
		});
		postln("this.class: " ++ this.class);
		postln("csvPath: " ++ csvPath);
		postln("SamplePaths size: " ++ samplePaths.size);
		postln("SamplePath[0]: " ++ samplePaths[0]);
		^LinkedList.newFrom(samplePaths);
	}
}




